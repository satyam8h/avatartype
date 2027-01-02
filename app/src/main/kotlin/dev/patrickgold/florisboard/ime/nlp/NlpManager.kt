/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): timing hooks for the Typing Lab;
 * typing no longer waits while dictionaries load;
 * learning from typed text;
 * results always arrive in order, the bar keeps its state while a word is typed;
 * autocorrection;
 * a typed snippet name offers the snippet; Hindi script mode.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.nlp

import android.content.Context
import android.util.LruCache
import com.avatartype.latinime.SwipePath
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.clipboard.ClipSearch
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.lab.TypingLab
import dev.patrickgold.florisboard.ime.media.emoji.EmojiSuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.han.HanShapeBasedLanguageProvider
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.util.NetworkUtils
import dev.patrickgold.florisboard.subtypeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.florisboard.lib.kotlin.collectLatestIn
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.properties.Delegates

private const val BLANK_STR_PATTERN = "^\\s*$"

class NlpManager(context: Context) {
    private val blankStrRegex = Regex(BLANK_STR_PATTERN)

    private val prefs by FlorisPreferenceStore
    private val clipboardManager by context.clipboardManager()
    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val subtypeManager by context.subtypeManager()

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val clipboardSuggestionProvider = ClipboardSuggestionProvider(context)
    private val emojiSuggestionProvider = EmojiSuggestionProvider(context)
    // lock unnecessary because the map never changes
    private val providers = mapOf(
        LatinLanguageProvider.ProviderId to ProviderInstanceWrapper(LatinLanguageProvider(context)),
        HanShapeBasedLanguageProvider.ProviderId to ProviderInstanceWrapper(HanShapeBasedLanguageProvider(context)),
    )
    // One preload at a time. Nothing that runs while typing may wait for this.
    private val preloadGuard = Mutex()
    // lock unnecessary because values constant
    private val providersForceSuggestionOn = mutableMapOf<String, Boolean>()

    // Numbers the requests, so that an older result never replaces a newer one.
    private val requestCounter = AtomicLong()
    private val assembleGuard = Mutex()
    private val expandCollapseGuard = Mutex()
    private val internalSuggestionsGuard = Mutex()
    private var internalSuggestions by Delegates.observable(0L to listOf<SuggestionCandidate>()) { _, _, _ ->
        scope.launch { assembleCandidates() }
    }

    private val _activeCandidatesFlow = MutableStateFlow(listOf<SuggestionCandidate>())
    val activeCandidatesFlow = _activeCandidatesFlow.asStateFlow()
    inline var activeCandidates
        get() = activeCandidatesFlow.value
        private set(v) {
            _activeCandidatesFlow.value = v
        }

    val debugOverlaySuggestionsInfos = LruCache<Long, Pair<String, SpellingResult>>(10)
    var debugOverlayVersion = MutableStateFlow(0)

    init {
        clipboardManager.primaryClipFlow.collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.suggestion.enabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.clipboard.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.emoji.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        subtypeManager.activeSubtypeFlow.collectLatestIn(scope) { subtype ->
            preload(subtype)
        }
        prefs.glide.enabled.asFlow().collectLatestIn(scope) {
            preload(subtypeManager.activeSubtype)
        }
        prefs.suggestion.hindiScript.asFlow().collectLatestIn(scope) {
            preload(subtypeManager.activeSubtype)
        }
    }

    /**
     * Gets the punctuation rule from the currently active subtype and returns it. Falls back to a default one if the
     * subtype does not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getActivePunctuationRule(): PunctuationRule {
        return getPunctuationRule(subtypeManager.activeSubtype)
    }

    /**
     * Gets the punctuation rule from the given subtype and returns it. Falls back to a default one if the subtype does
     * not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getPunctuationRule(subtype: Subtype): PunctuationRule {
        return keyboardManager.resources.punctuationRules.value[subtype.punctuationRule] ?: PunctuationRule.Fallback
    }

    private fun getSpellingProvider(subtype: Subtype): SpellingProvider {
        return providers[subtype.nlpProviders.spelling]?.provider as? SpellingProvider
            ?: FallbackNlpProvider
    }

    private fun getSuggestionProvider(subtype: Subtype): SuggestionProvider {
        return providers[subtype.nlpProviders.suggestion]?.provider as? SuggestionProvider
            ?: FallbackNlpProvider
    }

    fun preload(subtype: Subtype) {
        scope.launch {
            emojiSuggestionProvider.preload(subtype)
            preloadGuard.withLock {
                subtype.nlpProviders.forEach { _, providerId ->
                    providers[providerId]?.let { provider ->
                        provider.createIfNecessary()
                        provider.preload(subtype)
                    }
                }
            }
        }
    }

    /**
     * Spell wrapper helper which calls the spelling provider and returns the result. Coroutine management must be done
     * by the source spell checker service.
     */
    suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
    ): SpellingResult {
        return getSpellingProvider(subtype).spell(
            subtype = subtype,
            word = word,
            precedingWords = precedingWords,
            followingWords = followingWords,
            maxSuggestionCount = maxSuggestionCount,
            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
            isPrivateSession = keyboardManager.activeState.isIncognitoMode,
        )
    }

    suspend fun determineLocalComposing(
        textBeforeSelection: CharSequence, breakIterators: BreakIteratorGroup, localLastCommitPosition: Int
    ): EditorRange {
        return getSuggestionProvider(subtypeManager.activeSubtype).determineLocalComposing(
            subtypeManager.activeSubtype, textBeforeSelection, breakIterators, localLastCommitPosition
        )
    }

    fun providerForcesSuggestionOn(subtype: Subtype): Boolean {
        return providersForceSuggestionOn.getOrPut(subtype.nlpProviders.suggestion) {
            getSuggestionProvider(subtype).forcesSuggestionOn
        }
    }

    fun isSuggestionOn(): Boolean =
        prefs.suggestion.enabled.get()
            || prefs.emoji.suggestionEnabled.get()
            || providerForcesSuggestionOn(subtypeManager.activeSubtype)

    fun suggest(subtype: Subtype, content: EditorContent) {
        val request = requestCounter.incrementAndGet()
        val keyLiftNs = TypingLab.takeKeyLift()
        scope.launch {
            // The next letter is already there: don't let it wait for a result that nobody will see.
            if (request < requestCounter.get()) return@launch
            val emojiSuggestions = when {
                prefs.emoji.suggestionEnabled.get() -> {
                    emojiSuggestionProvider.suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = prefs.emoji.suggestionCandidateMaxCount.get(),
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = keyboardManager.activeState.isIncognitoMode,
                    )
                }
                else -> emptyList()
            }
            val suggestions = when {
                emojiSuggestions.isNotEmpty() && prefs.emoji.suggestionType.get().prefix.isNotEmpty() -> {
                    emptyList()
                }
                content.composingText.isBlank() && !isNextWordWanted(content) || editorInstance.isInAddress(content) -> {
                    emptyList()
                }
                else -> {
                    getSuggestionProvider(subtype).suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = 8,
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = keyboardManager.activeState.isIncognitoMode,
                    )
                }
            }
            internalSuggestionsGuard.withLock {
                if (internalSuggestions.first < request) {
                    internalSuggestions = request to buildList {
                        addAll(emojiSuggestions)
                        addAll(suggestions)
                    }
                    if (content.composingText.isNotBlank()) {
                        TypingLab.onSuggestionsReady(keyLiftNs)
                    }
                }
            }
        }
    }

    fun suggestDirectly(suggestions: List<SuggestionCandidate>) {
        internalSuggestions = requestCounter.incrementAndGet() to suggestions
    }

    fun clearSuggestions() {
        internalSuggestions = requestCounter.incrementAndGet() to emptyList()
    }

    fun getAutoCommitCandidate(): SuggestionCandidate? {
        // Autocorrections are made from the word at the cursor, not from the bar, which may be a letter behind.
        return activeCandidates.firstOrNull { it.isEligibleForAutoCommit && (it as? WordSuggestionCandidate)?.isAutocorrection != true }
    }

    /** Avatartype: what the word at the cursor should be replaced with, or null. */
    fun autocorrect(): String? {
        val subtype = subtypeManager.activeSubtype
        if (!prefs.suggestion.enabled.get() || getSuggestionProvider(subtype) !== latinProvider) return null
        return latinProvider.autocorrect(subtype, editorInstance.activeContent)
    }

    /** Avatartype: see [LatinLanguageProvider.letterAimedAt]. */
    fun letterAimedAt(letter: Char, offsetX: Float, offsetY: Float) = latinProvider.letterAimedAt(letter, offsetX, offsetY)

    /** Avatartype: whether words typed at the cursor turn into Hindi script. */
    fun isHindiScriptOn(): Boolean {
        val subtype = subtypeManager.activeSubtype
        return getSuggestionProvider(subtype) === latinProvider && latinProvider.isHindiScriptOn(subtype)
    }

    fun keepLatin(typedWord: String) = latinProvider.keepLatin(typedWord)

    fun rejectCorrection(typedWord: String) = latinProvider.rejectCorrection(typedWord)

    fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        return runBlocking { candidate.sourceProvider?.removeSuggestion(subtype, candidate) == true }.also { result ->
            if (result) {
                scope.launch {
                    // Need to re-trigger the suggestions algorithm
                    if (candidate is ClipboardSuggestionCandidate) {
                        assembleCandidates()
                    } else {
                        suggest(subtypeManager.activeSubtype, editorInstance.activeContent)
                    }
                }
            }
        }
    }

    /** Avatartype: passes on text the user has finished typing. See [SuggestionProvider.learn]. */
    fun learn(text: String, from: Int, isFromStart: Boolean) {
        val subtype = subtypeManager.activeSubtype
        scope.launch {
            getSuggestionProvider(subtype).learn(subtype, text, from, isFromStart)
        }
    }

    private val latinProvider
        get() = providers.getValue(LatinLanguageProvider.ProviderId).provider as LatinLanguageProvider

    suspend fun learnedWordCount(): Int = latinProvider.learnedWordCount()

    suspend fun forgetLearnedWords() = latinProvider.forgetLearnedWords()

    /** Whether next words may be suggested here: not for passwords, numbers, addresses and the like. */
    private fun isNextWordWanted(content: EditorContent): Boolean {
        val state = keyboardManager.activeState
        return prefs.suggestion.nextWordEnabled.get() && state.isComposingEnabled && when (state.keyVariation) {
            KeyVariation.NORMAL -> true
            // The address bar of a browser is a search as well, as long as no address is in it.
            KeyVariation.URI -> !editorInstance.isInAddress(content)
            else -> false
        }
    }

    /** Avatartype: whether words can be swiped in the language that is being typed. */
    fun canSwipe(): Boolean {
        val subtype = subtypeManager.activeSubtype
        return getSuggestionProvider(subtype) === latinProvider && latinProvider.canSwipe(subtype)
    }

    /** Avatartype: the words a swipe can mean at the cursor, the likeliest first. */
    suspend fun swipe(path: SwipePath, maxCount: Int): List<String> =
        latinProvider.swipe(subtypeManager.activeSubtype, path, maxCount)

    /** Avatartype: these words were found for a swipe, and the first one is being typed. */
    fun onSwiped(words: List<String>) = latinProvider.onSwiped(words)

    private fun assembleCandidates(): Unit = runBlocking {
        // One at a time, or an older list could overwrite a newer one.
        assembleGuard.withLock {
            val candidates = when {
                isSuggestionOn() -> {
                    clipboardSuggestionProvider.suggest(
                        subtype = Subtype.DEFAULT,
                        content = editorInstance.activeContent,
                        maxCandidateCount = 8,
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = keyboardManager.activeState.isIncognitoMode,
                    ).ifEmpty {
                        buildList {
                            internalSuggestionsGuard.withLock {
                                addAll(internalSuggestions.second)
                            }
                            // In the right place: the two best words stay where they are.
                            ClipSearch.snippetFor(clipboardManager.currentHistory, editorInstance.activeContent.composingText)
                                ?.takeIf { !clipboardManager.isDeviceLocked() }
                                ?.let { add(minOf(2, size), SnippetSuggestionCandidate(it)) }
                        }
                    }
                }
                else -> emptyList()
            }
            activeCandidates = candidates
            autoExpandCollapseSmartbarActions()
        }
    }

    /** Shows the toolbar if there is nothing to suggest, and hides it otherwise. */
    fun autoExpandCollapseSmartbarActions() {
        if (!prefs.smartbar.enabled.get()) {// || !prefs.smartbar.sharedActionsAutoExpandCollapse.get()) {
            return
        }
        // TODO: this is a mess and needs to be cleaned up in v0.5 with the NLP development
        /*if (keyboardManager.inputEventDispatcher.isRepeatableCodeLastDown()
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.DELETE)
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.FORWARD_DELETE)
            || keyboardManager.activeState.isActionsOverflowVisible
        ) {
            return // We do not auto switch if a repeatable action key was last pressed or if the actions overflow
                   // menu is visible to prevent annoying UI changes
        }*/
        scope.launch {
            // Looks at the state as it is now, so that the last of several calls is always right.
            expandCollapseGuard.withLock {
                val content = editorInstance.activeContent
                val wasExpanded = prefs.smartbar.sharedActionsExpanded.get()
                val isExpanded = when {
                    content.selection.isSelectionMode -> true
                    activeCandidates.isNotEmpty() || NlpInlineAutofill.suggestions.value.isNotEmpty() -> false
                    // Nothing to suggest just now: don't flip to the toolbar in the middle of a sentence.
                    content.composingText.isNotBlank() -> wasExpanded
                    isNextWordWanted(content) && content.textBeforeSelection.isNotBlank() -> wasExpanded
                    else -> true
                }
                // This is saved to storage, so only when it changes, not on every letter.
                if (isExpanded != wasExpanded) {
                    prefs.smartbar.sharedActionsExpandWithAnimation.set(false)
                    prefs.smartbar.sharedActionsExpanded.set(isExpanded)
                }
            }
        }
    }

    fun addToDebugOverlay(word: String, info: SpellingResult) {
        debugOverlaySuggestionsInfos.put(System.currentTimeMillis(), word to info)
        debugOverlayVersion.update { it + 1 }
    }

    fun clearDebugOverlay() {
        debugOverlaySuggestionsInfos.evictAll()
        debugOverlayVersion.update { it + 1 }
    }

    private class ProviderInstanceWrapper(val provider: NlpProvider) {
        private var isInstanceAlive = AtomicBoolean(false)

        suspend fun createIfNecessary() {
            if (!isInstanceAlive.getAndSet(true)) provider.create()
        }

        suspend fun preload(subtype: Subtype) {
            provider.preload(subtype)
        }

        suspend fun destroyIfNecessary() {
            if (isInstanceAlive.getAndSet(true)) provider.destroy()
        }
    }

    inner class ClipboardSuggestionProvider internal constructor(private val context: Context) : SuggestionProvider {
        private var lastClipboardItemId: Long = -1

        override val providerId = "org.florisboard.nlp.providers.clipboard"

        override suspend fun create() {
            // Do nothing
        }

        override suspend fun preload(subtype: Subtype) {
            // Do nothing
        }

        override suspend fun suggest(
            subtype: Subtype,
            content: EditorContent,
            maxCandidateCount: Int,
            allowPossiblyOffensive: Boolean,
            isPrivateSession: Boolean,
        ): List<SuggestionCandidate> {
            // Check if enabled
            if (!prefs.clipboard.suggestionEnabled.get()) return emptyList()

            val currentItem = validateClipboardItem(clipboardManager.primaryClip, lastClipboardItemId, content.text)
                ?: return emptyList()

            return buildList {
                val now = System.currentTimeMillis()
                if ((now - currentItem.creationTimestampMs) < prefs.clipboard.suggestionTimeout.get() * 1000) {
                    add(ClipboardSuggestionCandidate(currentItem, sourceProvider = this@ClipboardSuggestionProvider, context = context))
                    if (currentItem.isSensitive) {
                        return@buildList
                    }
                    if (currentItem.type == ItemType.TEXT) {
                        val text = currentItem.stringRepresentation()
                        val matches = buildList {
                            addAll(NetworkUtils.getEmailAddresses(text))
                            addAll(NetworkUtils.getUrls(text))
                            addAll(NetworkUtils.getPhoneNumbers(text))
                        }
                        matches.forEachIndexed { i, match ->
                            val isUniqueMatch = matches.subList(0, i).all { prevMatch ->
                                prevMatch.value != match.value && prevMatch.range.intersect(match.range).isEmpty()
                            }
                            if (match.value != text && isUniqueMatch) {
                                add(ClipboardSuggestionCandidate(
                                    clipboardItem = currentItem.copy(
                                        // TODO: adjust regex of phone number so we don't need to manually strip the
                                        //  parentheses from the match results
                                        text = if (match.value.startsWith("(") && match.value.endsWith(")")) {
                                            match.value.substring(1, match.value.length - 1)
                                        } else {
                                            match.value
                                        }
                                    ),
                                    sourceProvider = this@ClipboardSuggestionProvider,
                                    context = context,
                                ))
                            }
                        }
                    }
                }
            }
        }

        override suspend fun notifySuggestionAccepted(subtype: Subtype, candidate: SuggestionCandidate) {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
            }
        }

        override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
            // Do nothing
        }

        override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
                return true
            }
            return false
        }

        override suspend fun getListOfWords(subtype: Subtype): List<String> {
            return emptyList()
        }

        override suspend fun getFrequencyForWord(subtype: Subtype, word: String): Double {
            return 0.0
        }

        override suspend fun destroy() {
            // Do nothing
        }

        private fun validateClipboardItem(currentItem: ClipboardItem?, lastItemId: Long, contentText: String) =
            currentItem?.takeIf {
                // Check if already used
                it.id != lastItemId
                    // Check if content is empty
                    && contentText.isBlank()
                    // Check if clipboard content has any valid characters
                    && !currentItem.text.isNullOrBlank()
                    && !blankStrRegex.matches(currentItem.text)
            }
    }
}

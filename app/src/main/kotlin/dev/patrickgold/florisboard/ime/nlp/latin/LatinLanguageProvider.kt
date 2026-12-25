/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): real word suggestions and spell checking from the AOSP LatinIME
 * engine with its English dictionary (replaces the empty placeholder and the demo spelling results);
 * timing hook for the Typing Lab;
 * Hinglish, names and modern words next to English;
 * next words, and learning from what the user types;
 * offers unknown words as typed;
 * autocorrection, using where the finger hit the keys;
 * Hindi script mode.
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

package dev.patrickgold.florisboard.ime.nlp.latin

import android.content.Context
import androidx.core.os.UserManagerCompat
import com.avatartype.latinime.HindiScript
import com.avatartype.latinime.SuggestionEngine
import com.avatartype.latinime.SwipePath
import com.avatartype.latinime.TapHabit
import com.avatartype.latinime.Taps
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.lab.CorrectionList
import dev.patrickgold.florisboard.ime.lab.TypingLab
import dev.patrickgold.florisboard.ime.nlp.SpellingProvider
import dev.patrickgold.florisboard.ime.nlp.SpellingResult
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.lib.devtools.flogDebug
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.florisboard.lib.devtools.flogInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.florisboard.lib.android.readText
import org.florisboard.lib.android.showShortToast
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class LatinLanguageProvider(context: Context) : SpellingProvider, SuggestionProvider {
    companion object {
        // Default user ID used for all subtypes, unless otherwise specified.
        // See `ime/core/Subtype.kt` Line 210 and 211 for the default usage
        const val ProviderId = "org.florisboard.nlp.providers.latin"

        // Avatartype: the dictionaries ship in the APK assets and are copied out once per app build, because the
        // native engine memory-maps real files.
        private const val DictAssetDir = "ime/dict/latinime"
        private const val EnglishDict = "main_en.dict"
        private const val HinglishDict = "hinglish.dict"
        private const val HinglishSpellingsDict = "hinglish_spellings.dict"
        private const val NamesDict = "names.dict"
        private const val ShortFormsDict = "short_forms.dict"
        private const val NextWords = "next_words.bin"
        private const val DictDirName = "latinime"
        private const val SwipeModel = "ime/swipe/encoder.bin"

        // Longest time the space bar may wait for a correction that isn't ready yet.
        private const val MaxAutocorrectWaitMs = 80L

        // What was learned from the user. In noBackupFilesDir, so it never leaves the phone with a backup.
        private const val LearnedDirName = "learned"
        private const val LearnedFileName = "words.txt"
        private const val TapHabitFileName = "taps.txt"
        private const val HindiChoicesFileName = "hindi.txt"
        private const val DamagedFileName = "words-damaged.txt"
        private const val SaveDelayMs = 3_000L
        private const val EngineLanguage = "en"
    }

    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val editorInstance by context.editorInstance()

    private val engineGuard = Mutex()
    @Volatile
    private var engine: SuggestionEngine? = null

    /** The latest answer of the engine for a word at the cursor. */
    private class Answer(val word: String, val textBefore: String, val autocorrection: String?, val isKnownWord: Boolean)
    @Volatile
    private var lastAnswer: Answer? = null
    /** Where the user's fingers usually land. */
    private val tapHabit = TapHabit()
    private val tapHabitFile: File
        get() = File(File(appContext.noBackupFilesDir, LearnedDirName), TapHabitFileName)
    /** Words the user took back. The engine knows them too, but only a moment later. */
    private val rejectedWords = ConcurrentHashMap.newKeySet<String>()
    private var engineLoadFailed = false

    /** The words found for the latest swipe; the first one was typed. */
    @Volatile
    private var lastSwipe: List<String> = emptyList()

    private val saveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val saveGuard = Mutex()
    private val isSavePlanned = AtomicBoolean(false)
    private val learnedFile: File
        get() = File(File(appContext.noBackupFilesDir, LearnedDirName), LearnedFileName)

    private val hindi by lazy {
        HindiTyping(appContext, saveScope) { File(File(appContext.noBackupFilesDir, LearnedDirName), HindiChoicesFileName) }
    }

    override val providerId = ProviderId

    override suspend fun create() {
        // Nothing language-independent to set up.
    }

    override suspend fun preload(subtype: Subtype) {
        withContext(Dispatchers.IO) {
            val engine = getEngine(subtype)
            if (engine != null && prefs.glide.enabled.get()) {
                prepareSwipe(engine)
            }
            if (engine != null && prefs.suggestion.hindiScript.get()) {
                hindi.load()
            }
        }
    }

    /** Whether words typed in Latin letters turn into Hindi script here. */
    fun isHindiScriptOn(subtype: Subtype): Boolean = prefs.suggestion.hindiScript.get() && prefs.suggestion.enabled.get() &&
        subtype.primaryLocale.language == EngineLanguage && editorInstance.isHindiAllowed

    /**
     * The suggestion engine for this subtype, or null if its language has no dictionary yet or the engine can't
     * start. Never throws: a broken engine must not take the keyboard down with it.
     */
    private suspend fun getEngine(subtype: Subtype): SuggestionEngine? {
        if (subtype.primaryLocale.language != EngineLanguage) {
            return null
        }
        return engineGuard.withLock {
            val current = engine
            if (current != null || engineLoadFailed) {
                current
            } else if (!UserManagerCompat.isUserUnlocked(appContext)) {
                // After a restart nothing can be read before the first unlock. Try again later.
                null
            } else {
                val opened = openEngine()
                engine = opened
                engineLoadFailed = opened == null
                opened
            }
        }
    }

    private suspend fun openEngine(): SuggestionEngine? = withContext(Dispatchers.IO) {
        try {
            if (!SuggestionEngine.isNativeAvailable()) {
                flogError { "Suggestion engine library not available: ${SuggestionEngine.getNativeLoadError()}" }
                return@withContext null
            }
            val files = copyDictionaries(listOf(EnglishDict, HinglishDict, HinglishSpellingsDict, NamesDict, ShortFormsDict, NextWords))
            val dictFile = files.getValue(EnglishDict)
            val opened = SuggestionEngine.open(
                dictFile, files[HinglishDict], files[HinglishSpellingsDict], files[NamesDict],
                files[ShortFormsDict], files[NextWords], Locale.ENGLISH
            )
            if (opened == null) {
                flogError { "Could not open dictionary ${dictFile.path}" }
            } else {
                try {
                    if (tapHabitFile.isFile) tapHabit.load(tapHabitFile.readText())
                } catch (e: IOException) {
                    flogError { "The tap habit can't be read: $e" }
                }
                if (!opened.loadLearned(learnedFile)) {
                    flogError { "The learned words can't be read, starting again" }
                    learnedFile.renameTo(File(learnedFile.parentFile, DamagedFileName))
                }
                flogInfo { "Suggestion engine ready (${dictFile.length()} bytes dictionary)" }
            }
            opened
        } catch (e: Throwable) {
            flogError { "Failed to start the suggestion engine: $e" }
            null
        }
    }

    private fun copyDictionaries(names: List<String>): Map<String, File> {
        val dir = File(appContext.noBackupFilesDir, DictDirName)
        dir.mkdirs()
        val files = names.associateWith { File(dir, "${BuildConfig.BUILD_COMMIT_HASH.take(10)}-$it") }
        // Remove the copies of older builds.
        dir.listFiles()?.forEach { file ->
            if (file !in files.values) {
                file.delete()
            }
        }
        for ((name, target) in files) {
            if (target.isFile && target.length() > 0) continue
            val tmp = File(dir, "${target.name}.tmp")
            appContext.assets.open("$DictAssetDir/$name").use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            check(tmp.renameTo(target)) { "Could not move dictionary $name into place" }
        }
        return files
    }

    override suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
    ): SpellingResult {
        val engine = getEngine(subtype) ?: return SpellingResult.validWord()
        engine.setHinglishEnabled(prefs.suggestion.hinglishEnabled.get())
        if (word.isBlank() || word.any { !it.isLetter() && it != '\'' && it != '’' && it != '-' || HindiScript.isHindiLetter(it) }) {
            // Numbers, codes, emails etc. aren't spell checked, and there is no Hindi spell checker.
            return SpellingResult.validWord()
        }
        return withContext(Dispatchers.Default) {
            if (engine.isValidWord(word)) {
                SpellingResult.validWord()
            } else {
                val textBefore = if (precedingWords.isEmpty()) "" else precedingWords.joinToString(" ") + " "
                val result = engine.spell(word, textBefore, maxSuggestionCount, !allowPossiblyOffensive)
                SpellingResult.typo(result.candidates.map { it.word }.toTypedArray())
            }
        }
    }

    override suspend fun suggest(
        subtype: Subtype,
        content: EditorContent,
        maxCandidateCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
    ): List<SuggestionCandidate> {
        val composing = content.composingText
        if (composing.isBlank()) {
            // Next words: after a space, or right after a picked suggestion, which brings its own space. An empty field
            // shows none, so that the toolbar stays.
            val last = content.textBeforeSelection.lastOrNull()
            if (!content.selection.isCursorMode || content.textBeforeSelection.isBlank()
                || last == null || !last.isWhitespace() && !last.isLetter()
            ) {
                return emptyList()
            }
        }
        if (isHindiScriptOn(subtype)) {
            // Like the dictionaries, the model isn't read before the first unlock after a restart.
            if (getEngine(subtype) == null) return emptyList()
            return hindi.suggest(composing, textBeforeWord(content), maxCandidateCount, this)
        }
        val swiped = lastSwipe
        if (composing.isNotEmpty() && composing == swiped.firstOrNull()) {
            // What else the swipe could have meant is more useful than words that start with this one.
            return swiped.mapIndexed { index, word ->
                WordSuggestionCandidate(
                    text = word,
                    confidence = (swiped.size - index).toDouble() / swiped.size,
                    sourceProvider = this@LatinLanguageProvider,
                )
            }
        }
        val engine = getEngine(subtype) ?: return emptyList()
        engine.setHinglishEnabled(prefs.suggestion.hinglishEnabled.get())
        engine.setCapitalizing(prefs.correction.autoCapitalization.get())
        val textBefore = textBeforeWord(content)
        val taps = tapHabit.corrected(composing, editorInstance.taps.of(composing))
        val result = withContext(Dispatchers.Default) {
            TypingLab.timeEngine {
                engine.suggest(composing, textBefore, maxCandidateCount, !allowPossiblyOffensive, taps)
            }
        }
        val autocorrection = result.autocorrection?.takeIf {
            isAutocorrectWanted(content, textBefore) && composing.lowercase() !in rejectedWords
        }
        if (composing.isNotEmpty()) {
            lastAnswer = Answer(composing, textBefore, result.autocorrection, result.isTypedWordValid)
        }
        val count = result.candidates.size
        val candidates = result.candidates.mapIndexedTo(mutableListOf()) { index, candidate ->
            WordSuggestionCandidate(
                text = candidate.word,
                confidence = (count - index).toDouble() / count,
                isEligibleForAutoCommit = index == 0 && candidate.word == autocorrection,
                isAutocorrection = index == 0 && candidate.word == autocorrection,
                isEligibleForUserRemoval = !candidate.word.contains(' '),
                sourceProvider = this@LatinLanguageProvider,
            )
        }
        // If the word is going to be replaced, one tap has to be enough to keep it.
        if (candidates.firstOrNull()?.isAutocorrection == true || result.isNewWordLikely && editorInstance.isLearningAllowed) {
            candidates.add(
                index = candidates.size.coerceAtMost(1),
                element = WordSuggestionCandidate(
                    text = result.typedWord,
                    isEligibleForUserRemoval = false,
                    sourceProvider = this@LatinLanguageProvider,
                    isTypedWord = true,
                ),
            )
        }
        return candidates
    }

    private fun textBeforeWord(content: EditorContent) = if (content.localComposing.isValid) {
        content.text.substring(0, content.localComposing.start.coerceIn(0, content.text.length))
    } else {
        content.textBeforeSelection
    }

    /** Whether the word at the cursor may be corrected at all. */
    private fun isAutocorrectWanted(content: EditorContent, textBefore: String): Boolean {
        val before = textBefore.lastOrNull()
        return prefs.correction.autocorrectEnabled.get() && editorInstance.isAutocorrectAllowed &&
            // Not a part of an address, a user name or a code: "www.goggle", "@satyma", "x_vlaue"
            (before == null || before.isWhitespace() || before in "\"'“‘([¿¡") &&
            content.textAfterSelection.firstOrNull()?.isLetterOrDigit() != true
    }

    /**
     * What the word at the cursor should be replaced with now that the user goes on, or null. Called on the main
     * thread. Usually the answer is already there; for very fast typing this waits a moment for it, but never for
     * dictionaries that are still loading.
     */
    fun autocorrect(subtype: Subtype, content: EditorContent): String? {
        val word = content.composingText
        if (word.isBlank() || subtype.primaryLocale.language != EngineLanguage) return null
        if (isHindiScriptOn(subtype)) return hindi.convert(word, textBeforeWord(content))
        // A swiped word is from the dictionary, and wrong ones are changed in the bar.
        if (word == lastSwipe.firstOrNull()) return null
        val textBefore = textBeforeWord(content)
        if (!isAutocorrectWanted(content, textBefore) || word.lowercase() in rejectedWords) return null
        val rawTaps = editorInstance.taps.of(word)
        lastAnswer?.let { answer ->
            if (answer.word == word && answer.textBefore == textBefore) {
                learnTaps(word, answer, rawTaps)
                return answer.autocorrection
            }
        }
        val engine = engine ?: return null
        val taps = tapHabit.corrected(word, rawTaps)
        val pending = saveScope.async(Dispatchers.Default) {
            val result = engine.suggest(word, textBefore, 4, prefs.suggestion.blockPossiblyOffensive.get(), taps)
            Answer(word, textBefore, result.autocorrection, result.isTypedWordValid)
        }
        val answer = runBlocking { withTimeoutOrNull(MaxAutocorrectWaitMs) { pending.await() } } ?: return null
        learnTaps(word, answer, rawTaps)
        return answer.autocorrection
    }

    /** Whether there is a dictionary to swipe words from. */
    fun canSwipe(subtype: Subtype): Boolean = subtype.primaryLocale.language == EngineLanguage

    private fun prepareSwipe(engine: SuggestionEngine) {
        if (engine.isSwipeReady) return
        try {
            val isReady = engine.prepareSwipe(appContext.assets.open(SwipeModel).use { it.readBytes() })
            if (!isReady) flogError { "The swipe model can't be used" }
        } catch (e: Throwable) {
            flogError { "Failed to prepare swipe typing: $e" }
        }
    }

    /** The words [path] can mean at the cursor, the likeliest first. Empty while the engine is still loading. */
    suspend fun swipe(subtype: Subtype, path: SwipePath, maxCount: Int): List<String> {
        if (!canSwipe(subtype)) return emptyList()
        val engine = engine ?: return emptyList()
        engine.setHinglishEnabled(prefs.suggestion.hinglishEnabled.get())
        val before = editorInstance.activeContent.textBeforeSelection
        // The swiped word gets a space in front of it, see EditorInstance.commitGesture.
        val textBefore = if (before.isEmpty() || before.last().isWhitespace()) before else "$before "
        return withContext(Dispatchers.Default) {
            engine.swipe(path, textBefore, maxCount, prefs.suggestion.blockPossiblyOffensive.get())
        }
    }

    fun onSwiped(words: List<String>) {
        lastSwipe = words
    }

    /** The letter the user most likely aimed at with this tap. Called on the main thread for every tap near a border. */
    fun letterAimedAt(letter: Char, offsetX: Float, offsetY: Float): Char = tapHabit.aimedAt(letter, offsetX, offsetY)

    /** Learns where the fingers land from a word that is known, or that has a clear correction. */
    private fun learnTaps(word: String, answer: Answer, taps: Taps.Offsets?) {
        if (!editorInstance.isLearningAllowed) return
        val meant = answer.autocorrection ?: if (answer.isKnownWord) word else return
        tapHabit.learn(word, meant, taps)
    }

    /** The user took back the change from Latin letters to Hindi script. */
    fun keepLatin(typedWord: String) = hindi.keepLatin(typedWord)

    /** The user took back a correction: this word is left alone from now on. */
    fun rejectCorrection(typedWord: String) {
        rejectedWords.add(typedWord.lowercase())
        lastAnswer = null
        val engine = engine ?: return
        saveScope.launch { engine.rejectCorrection(typedWord) }
    }

    override suspend fun notifySuggestionAccepted(subtype: Subtype, candidate: SuggestionCandidate) {
        if (candidate is WordSuggestionCandidate && candidate.typedLatin != null) {
            if (editorInstance.isLearningAllowed) {
                hindi.onPicked(candidate.typedLatin, candidate.text.toString())
                planSave()
            }
            return
        }
        if (candidate is WordSuggestionCandidate && candidate.isTypedWord) {
            rejectCorrection(candidate.text.toString())
        }
        if (candidate is WordSuggestionCandidate && candidate.isTypedWord && editorInstance.isLearningAllowed) {
            getEngine(subtype)?.keepWord(candidate.text.toString())
            planSave()
        }
    }

    override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        flogDebug { candidate.toString() }
    }

    override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        val engine = getEngine(subtype) ?: return false
        engine.removeWord(candidate.text.toString())
        planSave()
        saveScope.launch {
            appContext.showShortToast(R.string.suggestion__word_removed, "word" to candidate.text)
        }
        return true
    }

    override suspend fun learn(subtype: Subtype, text: String, from: Int, isFromStart: Boolean) {
        // The engine only knows words in Latin letters.
        if (text.substring(from.coerceIn(0, text.length)).any { HindiScript.isHindiLetter(it) }) return
        val engine = getEngine(subtype) ?: return
        engine.learn(text, from, isFromStart)
        planSave()
    }

    /** Saves what was learned a moment later, together with whatever else is learned until then. */
    private fun planSave() {
        if (isSavePlanned.getAndSet(true)) return
        saveScope.launch {
            delay(SaveDelayMs)
            isSavePlanned.set(false)
            saveLearned()
        }
    }

    private suspend fun saveLearned() = saveGuard.withLock {
        hindi.saveChoices()
        tapHabit.takeChanges()?.let { content ->
            try {
                tapHabitFile.parentFile?.mkdirs()
                SuggestionEngine.saveLearned(tapHabitFile, content)
            } catch (e: IOException) {
                flogError { "Could not save the tap habit: $e" }
            }
        }
        val content = engineGuard.withLock { engine }?.takeLearnedChanges() ?: return@withLock
        try {
            learnedFile.parentFile?.mkdirs()
            SuggestionEngine.saveLearned(learnedFile, content)
        } catch (e: IOException) {
            // The next change is saved together with everything that is known by then.
            flogError { "Could not save the learned words: $e" }
        }
    }

    suspend fun learnedWordCount(): Int {
        return engineGuard.withLock { engine }?.learnedWordCount() ?: 0
    }

    suspend fun forgetLearnedWords() = withContext(Dispatchers.IO) {
        saveGuard.withLock {
            engineGuard.withLock { engine }?.clearLearned()
            tapHabit.clear()
            hindi.forgetChoices()
            CorrectionList.clear(appContext)
            learnedFile.parentFile?.listFiles()?.forEach { it.delete() }
        }
        saveLearned()
    }

    override suspend fun getListOfWords(subtype: Subtype): List<String> {
        // Swipe typing takes the words from the engine.
        return emptyList()
    }

    override suspend fun getFrequencyForWord(subtype: Subtype, word: String): Double {
        return 0.0
    }

    override suspend fun destroy() {
        saveLearned()
        engineGuard.withLock {
            engine?.close()
            engine = null
        }
    }
}

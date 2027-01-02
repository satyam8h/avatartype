/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): no suggestions in fields that ask for none (TYPE_TEXT_FLAG_NO_SUGGESTIONS), except
 * searches and address bars (SearchFields);
 * words the user has typed are passed on for learning;
 * autocorrection with undo;
 * long pastes are sent in pieces, never with a space in front; Copy and Cut ask the app itself first;
 * code mode in code editors (CodeApps); a clip search ends in a new field; a snippet replaces its typed name;
 * Hindi script only where words are written; voice typing ends in a new field.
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

package dev.patrickgold.florisboard.ime.editor

import android.content.ClipDescription
import android.content.ContentUris
import android.content.Context
import android.view.KeyEvent
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.avatartype.latinime.Taps
import com.avatartype.latinime.TypedText
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardFileStorage
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.input.InputShiftState
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.text.composing.Appender
import dev.patrickgold.florisboard.ime.text.composing.Composer
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.florisboard.voiceTyping
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.florisboard.lib.android.showShortToastSync

class EditorInstance(context: Context) : AbstractEditorInstance(context) {
    companion object {
        private const val SPACE = " "
    }

    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val clipboardManager by context.clipboardManager()
    private val keyboardManager by context.keyboardManager()
    private val subtypeManager by context.subtypeManager()
    private val nlpManager by context.nlpManager()

    private val activeState get() = keyboardManager.activeState
    val autoSpace = AutoSpaceState()
    val phantomSpace = PhantomSpaceState()
    val massSelection = MassSelectionState()

    // Avatartype: finds out which words the user has typed, so that they can be learned. Only used on the main thread.
    private val typedText = TypedText { text, from, isFromStart -> nlpManager.learn(text, from, isFromStart) }
    private var isPasting = false

    /** Whether words may be learned in the current text field. */
    @Volatile
    var isLearningAllowed = false
        private set

    /** Where the finger hit the keys of the word at the cursor. */
    val taps = Taps()

    /** Whether a word may be corrected without asking in the current text field. */
    @Volatile
    var isAutocorrectAllowed = false
        private set

    /** Avatartype: the field belongs to a code editor or terminal, see [CodeApps]. */
    val codeModeFlow = MutableStateFlow(false)
    val isCodeMode: Boolean
        get() = codeModeFlow.value

    /** Whether Latin letters may be turned into Hindi script here: not in passwords, addresses and code. */
    @Volatile
    var isHindiAllowed = false
        private set

    /** A correction that has just been made. */
    data class Autocorrection(val typedWord: String, val correction: String)

    /**
     * Replaces the word at the cursor with [correction]. The space or punctuation after it has to be typed separately.
     */
    fun commitAutocorrection(correction: String): Autocorrection? {
        val typedWord = activeContent.composingText
        if (typedWord.isEmpty() || !super.finalizeComposingText(correction)) return null
        phantomSpace.setInactive()
        reportText(typedLength = correction.length)
        return Autocorrection(typedWord, correction)
    }

    /**
     * Gives the user the typed word back, if the cursor is still right behind the correction and the one character
     * typed after it. Returns false and does nothing otherwise.
     */
    fun undoAutocorrection(autocorrection: Autocorrection): Boolean {
        val content = activeContent
        val text = content.textBeforeSelection
        val start = text.lastIndexOf(autocorrection.correction)
        if (start < 0 || !content.selection.isCursorMode) return false
        val tail = text.substring(start + autocorrection.correction.length)
        if (tail.length !in 1..2 || tail.any { it.isLetterOrDigit() }) return false
        val restored = autocorrection.typedWord + tail
        if (!replaceBeforeCursor(text.length - start, restored)) return false
        autoSpace.setInactive()
        phantomSpace.setInactive()
        updateLastCommitPosition()
        reportText(typedLength = restored.length)
        return true
    }

    private fun currentInputConnection() = FlorisImeService.currentInputConnection()

    override fun handleStartInputView(editorInfo: FlorisEditorInfo, isRestart: Boolean) {
        // Avatartype: a clip search belongs to the field it was started in.
        if (!isRestart) dev.patrickgold.florisboard.ime.clipboard.ClipSearch.stop()
        if (!isRestart) endVoiceTyping()
        if (isRestart && editorInfo.initialSelection.end == 0) {
            // Many chat apps restart the input for the next message as soon as one was sent.
            typedText.onEnterAction()
        }
        if (!prefs.correction.rememberCapsLockState.get()) {
            activeState.inputShiftState = InputShiftState.UNSHIFTED
        }
        activeState.isActionsOverflowVisible = false
        activeState.isActionsEditorVisible = false
        super.handleStartInputView(editorInfo, isRestart)
        val keyboardMode = when (editorInfo.inputAttributes.type) {
            InputAttributes.Type.NUMBER -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.NUMERIC
            }
            InputAttributes.Type.PHONE -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.PHONE
            }
            InputAttributes.Type.TEXT -> {
                activeState.keyVariation = when (editorInfo.inputAttributes.variation) {
                    InputAttributes.Variation.EMAIL_ADDRESS,
                    InputAttributes.Variation.WEB_EMAIL_ADDRESS,
                    -> {
                        KeyVariation.EMAIL_ADDRESS
                    }
                    InputAttributes.Variation.PASSWORD,
                    InputAttributes.Variation.VISIBLE_PASSWORD,
                    InputAttributes.Variation.WEB_PASSWORD,
                    -> {
                        KeyVariation.PASSWORD
                    }
                    InputAttributes.Variation.URI -> {
                        KeyVariation.URI
                    }
                    else -> {
                        KeyVariation.NORMAL
                    }
                }
                KeyboardMode.CHARACTERS
            }
            else -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.CHARACTERS
            }
        }
        activeState.keyboardMode = keyboardMode
        activeState.isComposingEnabled = when (keyboardMode) {
            KeyboardMode.NUMERIC,
            KeyboardMode.PHONE,
            KeyboardMode.PHONE2,
            -> false
            else -> activeState.keyVariation != KeyVariation.PASSWORD &&
                prefs.suggestion.enabled.get() &&
                // Avatartype: respect fields that ask for no suggestions (terminals, code editors, ...)
                SearchFields.areSuggestionsAllowed(editorInfo)
        }
        activeState.isIncognitoMode = when (prefs.suggestion.incognitoMode.get()) {
            IncognitoMode.FORCE_OFF -> false
            IncognitoMode.FORCE_ON -> true
            IncognitoMode.DYNAMIC_ON_OFF -> {
                editorInfo.imeOptions.flagNoPersonalizedLearning || prefs.suggestion.forceIncognitoModeFromDynamic.get()
            }
        }
        updateLearning()
    }

    private fun endVoiceTyping() {
        val voiceTyping = appContext.voiceTyping()
        if (voiceTyping.isInitialized()) voiceTyping.value.cancel()
    }

    override fun handleFinishInputView() {
        endVoiceTyping()
        super.handleFinishInputView()
    }

    /** Whether words can be dictated here: not into passwords and numbers. */
    val isVoiceAllowed: Boolean
        get() = !activeInfo.isRawInputEditor && activeState.keyVariation != KeyVariation.PASSWORD &&
            activeState.keyboardMode != KeyboardMode.NUMERIC && activeState.keyboardMode != KeyboardMode.PHONE &&
            activeState.keyboardMode != KeyboardMode.PHONE2

    /** To be called when a text field was opened or incognito mode was switched. */
    fun updateLearning() {
        isLearningAllowed = prefs.suggestion.learnWords.get() && !activeState.isIncognitoMode &&
                // Not in fields for passwords, numbers, addresses, codes, ...
                activeState.isComposingEnabled && activeState.keyVariation == KeyVariation.NORMAL &&
                !activeInfo.isRawInputEditor && !activeInfo.inputAttributes.flagTextNoSuggestions
        typedText.onFieldOpened(isLearningAllowed)
        val attributes = activeInfo.inputAttributes
        codeModeFlow.value = prefs.keyboard.codeMode.get() && CodeApps.isCodeApp(activeInfo.packageName)
        isHindiAllowed = !isCodeMode && activeState.isComposingEnabled && activeState.keyVariation == KeyVariation.NORMAL &&
            !activeInfo.isRawInputEditor && !attributes.flagTextNoSuggestions
        // A single line that doesn't ask for corrections is a name, a search or something like that.
        isAutocorrectAllowed = !isCodeMode && activeState.isComposingEnabled && activeState.keyVariation == KeyVariation.NORMAL &&
            !activeInfo.isRawInputEditor && !attributes.flagTextNoSuggestions &&
            (attributes.flagTextAutoCorrect || attributes.flagTextMultiLine || attributes.flagTextImeMultiLine)
        taps.clear()
    }

    /** Whether the cursor is in the middle of a web address, where words would only be in the way. */
    fun isInAddress(content: EditorContent): Boolean =
        SearchFields.canHoldAddress(activeInfo) && SearchFields.endsInAddress(content.textBeforeSelection)

    override fun onContentReported() {
        reportText(typedLength = 0)
    }

    /** [typedLength] is how long the text is that the user has just typed or picked, 0 if nothing was typed. */
    private fun reportText(typedLength: Int) {
        val content = activeContent
        if (!content.selection.isCursorMode || massSelection.isActive) return
        val text = content.textBeforeSelection
        val isFromStart = content.offset <= 0
        when {
            content.textAfterSelection.firstOrNull()?.isLetterOrDigit() == true -> typedText.onInsideWord(text, isFromStart)
            typedLength > 0 -> typedText.onTyped(text, typedLength, isFromStart)
            else -> typedText.onReported(text, isFromStart)
        }
    }

    override fun handleSelectionUpdate(oldSelection: EditorRange, newSelection: EditorRange, composing: EditorRange) {
        autoSpace.setInactiveFromUpdate()
        phantomSpace.setInactiveFromUpdate()
        if (massSelection.isActive) {
            super.handleMassSelectionUpdate(newSelection, composing)
        } else {
            super.handleSelectionUpdate(oldSelection, newSelection, composing)
        }
    }

    override fun determineComposingEnabled(): Boolean {
        return activeState.isComposingEnabled && nlpManager.isSuggestionOn()
    }

    override fun determineComposer(composerName: ExtensionComponentName): Composer {
        return keyboardManager.resources.composers.value[composerName] ?: Appender
    }

    override fun shouldDetermineComposingRegion(editorInfo: FlorisEditorInfo): Boolean {
        return super.shouldDetermineComposingRegion(editorInfo) &&
            (phantomSpace.isInactive || phantomSpace.showComposingRegion)
    }

    /**
     * Sets the selection of the input editor to the specified [start] and [end] values. This method does nothing if
     * the input connection is not valid or if the input editor is raw.
     *
     * @param start The start of the selection (inclusive). May be any value ranging from -1 to positive infinity.
     * @param end The end of the selection (exclusive). May be any value ranging from -1 to positive infinity.
     *
     * @return True on success or if the selection is already at specified position, false otherwise.
     */
    fun setSelection(start: Int, end: Int): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val selection = EditorRange.normalized(start, end)
        return super.setSelection(selection)
    }

    private fun shouldInsertAutoSpaceBefore(text: String): Boolean {
        if (!prefs.correction.autoSpacePunctuation.get() || isCodeMode || text.isEmpty()) return false
        if (activeInfo.isRawInputEditor) return false
        if (activeState.keyVariation != KeyVariation.NORMAL || activeInfo.inputAttributes.flagTextNoSuggestions) return false

        val punctuationRule = nlpManager.getActivePunctuationRule()
        val textBefore = activeContent.getTextBeforeCursor(1)
        return textBefore.isNotEmpty() && !textBefore.last().isWhitespace() &&
            punctuationRule.symbolsFollowingAutoSpace.contains(text.first())
    }

    private fun shouldInsertAutoSpaceAfter(text: String): Boolean {
        if (!prefs.correction.autoSpacePunctuation.get() || isCodeMode || text.isEmpty()) return false
        if (activeInfo.isRawInputEditor) return false
        if (activeState.keyVariation != KeyVariation.NORMAL || activeInfo.inputAttributes.flagTextNoSuggestions) return false

        val punctuationRule = nlpManager.getActivePunctuationRule()
        val content = activeContent
        val textBefore = content.getTextBeforeCursor(3).let { textBefore ->
            if (autoSpace.isActive && textBefore.isNotEmpty() && textBefore.last() == ' ') {
                textBefore.dropLast(1)
            } else {
                textBefore
            }
        }
        return textBefore.isNotEmpty() && !textBefore.last().isWhitespace() &&
            content.currentWordText.all { !it.isDigit() } &&
            punctuationRule.symbolsPrecedingAutoSpace.contains(text.first())
    }

    override fun commitChar(char: String): Boolean {
        val isInsertAutoSpaceBeforeChar = shouldInsertAutoSpaceBefore(char)
        val isInsertAutoSpaceAfterChar = shouldInsertAutoSpaceAfter(char)
        val isDeletePreviousSpace = isInsertAutoSpaceAfterChar && autoSpace.isActive
        if (isInsertAutoSpaceAfterChar) {
            autoSpace.setActive()
        } else {
            autoSpace.setInactive()
        }
        val isPhantomSpaceActive = phantomSpace.determine(char)
        phantomSpace.setInactive()
        return super.commitChar(
            char = char,
            deletePreviousSpace = isDeletePreviousSpace,
            insertSpaceBeforeChar = isInsertAutoSpaceBeforeChar || isPhantomSpaceActive,
            insertSpaceAfterChar = isInsertAutoSpaceAfterChar,
        ).also {
            reportText(typedLength = char.length)
        }
    }

    /**
     * Commits the given [text] to this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * This method overwrites any selected text and replaces it with given [text]. If there is no
     * text selected (selection is in cursor mode), then this method will insert the [text] after
     * the cursor, then set the cursor position to the first character after the inserted text.
     *
     * @param text The text to commit.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    override fun commitText(text: String): Boolean {
        val isPhantomSpaceActive = phantomSpace.determine(text)
        autoSpace.setInactive()
        phantomSpace.setInactive()
        if (text.isEmpty()) {
            typedText.onDelete()
        }
        return if (isPhantomSpaceActive) {
            super.commitText("$SPACE$text")
        } else {
            super.commitText(text)
        }.also {
            reportText(typedLength = if (isPasting) 0 else text.length)
        }
    }

    /**
     * Completes the given [candidate] in the current composing region. Does nothing if the current
     * input editor is not rich or if the input connection is invalid.
     *
     * Current phantom space state is respected and a space char will be inserted accordingly.
     * Phantom space will be activated if the text is committed.
     *
     * @param candidate The candidate to complete in this editor.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun commitCompletion(candidate: SuggestionCandidate): Boolean {
        val text = candidate.text.toString()
        if (text.isEmpty() || activeInfo.isRawInputEditor) return false
        val content = activeContent
        return if (content.composing.isValid) {
            phantomSpace.setActive(showComposingRegion = false, candidate = candidate)
            super.finalizeComposingText(text).also {
                reportText(typedLength = text.length)
            }
        } else {
            val isPhantomSpaceActive = phantomSpace.determine(text)
            phantomSpace.setActive(showComposingRegion = false, candidate = candidate)
            return if (isPhantomSpaceActive) {
                super.commitText("$SPACE$text")
            } else {
                super.commitText(text)
            }.also {
                // handled in finalizeComposingText if content.composing.isValid
                updateLastCommitPosition()
                reportText(typedLength = text.length)
            }
        }
    }

    /**
     * Commit a word generated by a gesture.
     *
     * Ignores the current phantom space state and will insert a space depending on the character
     * before selection start. Phantom space will be activated if the text is committed.
     *
     * @param text The text to commit in this editor.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun commitGesture(text: String): Boolean {
        if (text.isEmpty() || activeInfo.isRawInputEditor) return false
        val isPhantomSpaceActive = phantomSpace.determine(text, forceActive = true)
        phantomSpace.setActive(showComposingRegion = true)
        return if (isPhantomSpaceActive) {
            super.commitText("$SPACE$text")
        } else {
            super.commitText(text)
        }.also {
            updateLastCommitPosition()
            reportText(typedLength = text.length)
        }
    }

    /** Avatartype: types a spoken phrase, with a space in front where one is needed. */
    fun commitVoice(text: String): Boolean {
        if (text.isEmpty() || !isVoiceAllowed) return false
        val isPhantomSpaceActive = phantomSpace.determine(text, forceActive = true)
        phantomSpace.setActive(showComposingRegion = false)
        return super.commitText(if (isPhantomSpaceActive) "$SPACE$text" else text).also {
            updateLastCommitPosition()
            // Not counted as typed: what the recognition got wrong must not be learned as the user's words.
            reportText(typedLength = 0)
        }
    }

    /**
     * Commits the given [ClipboardItem]. If the clip data is text (incl. HTML), it delegates to [commitText].
     * If the item has a content URI (and the EditText supports it), the item is committed as rich data.
     * This allows for committing (e.g) images.
     *
     * @param item The ClipboardItem to commit
     *
     * @return True on success, false if something went wrong.
     */
    fun commitClipboardItem(item: ClipboardItem?): Boolean {
        if (item == null) return false
        val mimeTypes = item.mimeTypes
        return when (item.type) {
            ItemType.TEXT -> {
                val text = item.fullText(appContext)
                if (text == null) {
                    appContext.showShortToastSync(R.string.clipboard__clip_text_missing)
                    return false
                }
                isPasting = true
                try {
                    commitPastedText(text).also {
                        updateLastCommitPosition()
                    }
                } finally {
                    isPasting = false
                }
            }
            ItemType.IMAGE, ItemType.VIDEO -> {
                item.uri ?: return false
                val id = ContentUris.parseId(item.uri)
                val file = ClipboardFileStorage.getFileForId(appContext, id)
                if (!file.exists()) return false
                val inputContentInfo = InputContentInfoCompat(
                    item.uri,
                    ClipDescription("clipboard media file", mimeTypes.toTypedArray()),
                    null,
                )
                val ic = currentInputConnection() ?: return false
                ic.finishComposingText()
                val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
                InputConnectionCompat.commitContent(ic, activeInfo.base, inputContentInfo, flags, null)
            }
        }.also {
            if (prefs.clipboard.historyHideOnPaste.get()) {
                keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
            }
        }
    }

    /** Avatartype: puts a snippet in the place of its name, which has just been typed. */
    fun commitSnippet(item: ClipboardItem): Boolean {
        if (activeContent.composingText.equals(item.snippetName, ignoreCase = true)) {
            super.finalizeComposingText("")
        }
        return commitClipboardItem(item)
    }

    /**
     * Avatartype: inserts pasted text as it is, without a space in front. A long text goes in pieces: one call to the app
     * may carry at most about 1 MB, and calls that wait to be handled share half a megabyte. So after every few pieces
     * this waits until the app has caught up, or the rest would be lost without any error.
     */
    private fun commitPastedText(text: String): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        if (text.length <= PasteChunkLength) {
            return super.commitText(text).also { reportText(typedLength = 0) }
        }
        val ic = currentInputConnection() ?: return false
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            var start = 0
            var sinceWait = 0
            while (start < text.length) {
                var end = minOf(start + PasteChunkLength, text.length)
                if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
                if (!ic.commitText(text.substring(start, end), 1)) {
                    appContext.showShortToastSync(R.string.clipboard__paste_stopped, "count" to "%,d".format(start))
                    return false
                }
                sinceWait += end - start
                start = end
                if (sinceWait >= PasteWaitAfter && start < text.length) {
                    // A call that returns a value is handled after all the pieces sent before it.
                    for (i in 0 until PasteWaitTries) {
                        if (ic.getTextBeforeCursor(1, 0) != null) break
                    }
                    sinceWait = 0
                }
            }
        } finally {
            ic.endBatchEdit()
        }
        reportText(typedLength = 0)
        appContext.showShortToastSync(R.string.clipboard__pasted_characters, "count" to "%,d".format(text.length))
        return true
    }

    /**
     * Executes a backward delete on this editor's text. If a text selection is active, all
     * characters inside this selection will be removed, else only the left-most character from
     * the cursor's position.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun deleteBackwards(unit: OperationUnit): Boolean {
        val content = activeContent
        if (unit == OperationUnit.CHARACTERS) {
            if (phantomSpace.isActive && content.currentWord.isValid && prefs.glide.immediateBackspaceDeletesWord.get()) {
                return deleteBackwards(OperationUnit.WORDS)
            }
        }
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return if (content.selection.isSelectionMode) {
            commitText("")
        } else {
            typedText.onDelete()
            runBlocking {
                deleteAroundCursor(unit, OperationScope.BEFORE_CURSOR, n = 1)
            }.also {
                reportText(typedLength = 0)
            }
        }
    }

    /**
     * Executes a backward delete on this editor's text. If a text selection is active, all
     * characters inside this selection will be removed, else only the left-most character from
     * the cursor's position.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun deleteForwards(unit: OperationUnit): Boolean {
        val content = activeContent
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return if (content.selection.isSelectionMode) {
            commitText("")
        } else runBlocking {
            deleteAroundCursor(unit, OperationScope.AFTER_CURSOR, n = 1)
        }
    }

    fun setSelectionSurrounding(n: Int, unit: OperationUnit, scope: OperationScope): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val content = activeContent
        val selection = content.selection
        val safeEditorBounds = content.safeEditorBounds
        if (selection.isNotValid) return false
        when (scope) {
            OperationScope.BEFORE_CURSOR -> {
                if (n <= 0) {
                    return setSelection(selection.end, selection.end)
                }
                val textToAnalyze = content.text.substring(0, content.localSelection.end)
                val length = runBlocking {
                    when (unit) {
                        OperationUnit.CHARACTERS -> breakIterators.measureLastUChars(textToAnalyze, n)
                        OperationUnit.WORDS -> breakIterators.measureLastUWords(textToAnalyze, n)
                    }
                }
                return setSelection((selection.end - length).coerceAtLeast(safeEditorBounds.start), selection.end)
            }
            OperationScope.AFTER_CURSOR -> {
                if (n <= 0) {
                    return setSelection(selection.start, selection.start)
                }
                val textToAnalyze = content.text.substring(content.localSelection.start)
                val length = runBlocking {
                    when (unit) {
                        OperationUnit.CHARACTERS -> breakIterators.measureUChars(textToAnalyze, n)
                        OperationUnit.WORDS -> breakIterators.measureUWords(textToAnalyze, n)
                    }
                }
                return setSelection(selection.start, (selection.start + length).coerceAtMost(safeEditorBounds.end))
            }
        }
    }

    /**
     * Performs a cut command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardCut(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        // Avatartype: the app copies the selection itself, so its size is never limited by the keyboard. The history
        // picks it up from the system clipboard.
        if (askAppTo(android.R.id.cut)) return true
        val text = activeContent.selectedText.ifBlank { currentInputConnection()?.getSelectedText(0) }
        if (text != null) {
            clipboardManager.addNewPlaintext(text.toString())
        } else {
            appContext.showShortToastSync("Failed to retrieve selected text requested to cut: Eiter selection state is invalid or an error occurred within the input connection.")
        }
        return deleteBackwards(OperationUnit.CHARACTERS)
    }

    /**
     * Performs a copy command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardCopy(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        if (askAppTo(android.R.id.copy)) {
            val activeSelection = activeContent.selection
            return setSelection(activeSelection.end, activeSelection.end)
        }
        val text = activeContent.selectedText.ifBlank { currentInputConnection()?.getSelectedText(0) }
        if (text != null) {
            clipboardManager.addNewPlaintext(text.toString())
        } else {
            appContext.showShortToastSync("Failed to retrieve selected text requested to copy: Eiter selection state is invalid or an error occurred within the input connection.")
        }
        val activeSelection = activeContent.selection
        return setSelection(activeSelection.end, activeSelection.end)
    }

    /** Avatartype: asks the app to copy or cut its selection. False if there is none or the app can't. */
    private fun askAppTo(action: Int): Boolean {
        if (activeInfo.isRawInputEditor || !activeContent.selection.isSelectionMode) return false
        // With its own clipboard that ignores the system one, the keyboard must take the text itself.
        if (prefs.clipboard.useInternalClipboard.get() && !prefs.clipboard.syncToFloris.get().shouldSyncSet) return false
        val ic = currentInputConnection() ?: return false
        ic.finishComposingText()
        return ic.performContextMenuAction(action)
    }

    /**
     * Performs a paste command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardPaste(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return commitClipboardItem(clipboardManager.primaryClip).also { result ->
            if (!result) {
                appContext.showShortToastSync("Failed to paste item.")
            }
        }
    }

    /**
     * Performs a select all on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardSelectAll(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val ic = currentInputConnection() ?: return false
        ic.finishComposingText()
        return if (activeInfo.isRawInputEditor) {
            sendDownUpKeyEvent(KeyEvent.KEYCODE_A, meta(ctrl = true))
        } else {
            ic.performContextMenuAction(android.R.id.selectAll)
        }
    }

    /**
     * Performs an enter key press on the current input editor.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performEnter(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return if (activeInfo.isRawInputEditor) {
            sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER)
        } else {
            commitText("\n")
        }
    }

    fun tryPerformEnterCommitRaw(): Boolean {
        return if (subtypeManager.activeSubtype.primaryLocale.language.startsWith("zh") && activeContent.composing.length > 0) {
            finalizeComposingText(activeContent.composingText)
        } else {
            false
        }
    }

    /**
     * Performs a given [action] on the current input editor.
     *
     * @param action The action to be performed on this editor instance.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performEnterAction(action: ImeOptions.Action): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val ic = currentInputConnection() ?: return false
        typedText.onEnterAction()
        return ic.performEditorAction(action.toInt())
    }

    /**
     * Undoes the last action.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performUndo(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true))
    }

    /**
     * Redoes the last Undo action.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performRedo(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true, shift = true))
    }

    override fun reset() {
        super.reset()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        massSelection.reset()
        typedText.onFieldClosed()
    }

    private fun PhantomSpaceState.determine(text: String, forceActive: Boolean = false): Boolean {
         val content = activeContent
         val selection = content.selection
         if (!(isActive || forceActive) || selection.isNotValid || selection.start <= 0 || text.isEmpty()) return false
         if (isInAddress(content)) return false
         val textBefore = content.getTextBeforeCursor(1)
         val punctuationRule = nlpManager.getActivePunctuationRule()
         if (!subtypeManager.activeSubtype.primaryLocale.supportsAutoSpace) return false;
         return textBefore.isNotEmpty() &&
             (punctuationRule.symbolsPrecedingPhantomSpace.contains(textBefore[textBefore.length - 1]) ||
                 textBefore[textBefore.length - 1].isLetterOrDigit()) &&
             (punctuationRule.symbolsFollowingPhantomSpace.contains(text[0]) || text[0].isLetterOrDigit())
    }

    class AutoSpaceState {
        companion object {
            private const val F_IS_ACTIVE = 0x1
            private const val F_STAY_ACTIVE_NEXT_UPDATE = 0x4
        }

        private val state = AtomicInteger(0)

        val isActive: Boolean
            get() = state.get() and F_IS_ACTIVE != 0

        val isInactive: Boolean
            get() = !isActive

        fun setActive(stayActiveNextUpdate: Boolean = true) {
            state.set(F_IS_ACTIVE or (if (stayActiveNextUpdate) F_STAY_ACTIVE_NEXT_UPDATE else 0))
        }

        fun setInactive() {
            state.set(0)
        }

        fun setInactiveFromUpdate() {
            state.updateAndGet { state ->
                if ((state and F_STAY_ACTIVE_NEXT_UPDATE) != 0) (state and F_STAY_ACTIVE_NEXT_UPDATE.inv()) else 0
            }
        }
    }

    class PhantomSpaceState {
        companion object {
            private const val F_IS_ACTIVE = 0x1
            private const val F_SHOW_COMPOSING_REGION = 0x2
            private const val F_STAY_ACTIVE_NEXT_UPDATE = 0x4
        }

        private val state = AtomicInteger(0)
        var candidateForRevert: SuggestionCandidate? = null
            private set

        val isActive: Boolean
            get() = state.get() and F_IS_ACTIVE != 0

        val isInactive: Boolean
            get() = !isActive

        val showComposingRegion: Boolean
            get() = state.get() and F_SHOW_COMPOSING_REGION != 0

        fun setActive(
            showComposingRegion: Boolean,
            stayActiveNextUpdate: Boolean = true,
            candidate: SuggestionCandidate? = null,
        ) {
            state.set(
                F_IS_ACTIVE
                    or (if (showComposingRegion) F_SHOW_COMPOSING_REGION else 0)
                    or (if (stayActiveNextUpdate) F_STAY_ACTIVE_NEXT_UPDATE else 0)
            )
            candidateForRevert = candidate
        }

        fun setInactive() {
            state.set(0)
            candidateForRevert = null
        }

        fun setInactiveFromUpdate() {
            val prevStateValue = state.getAndUpdate { state ->
                if ((state and F_STAY_ACTIVE_NEXT_UPDATE) != 0) (state and F_STAY_ACTIVE_NEXT_UPDATE.inv()) else 0
            }
            if ((prevStateValue and F_STAY_ACTIVE_NEXT_UPDATE) == 0) {
                candidateForRevert = null
            }
        }
    }

    inner class MassSelectionState {
        private val state = AtomicInteger(0)

        val isActive: Boolean
            get() = state.get() > 0

        val isInactive: Boolean
            get() = !isActive

        fun begin() {
            state.incrementAndGet()
        }

        fun end() {
            if (state.decrementAndGet() == 0) {
                // We need to emulate a selection update to update the content if mass selection has ended
                handleSelectionUpdate(EditorRange.Unspecified, activeContent.selection, EditorRange.Unspecified)
            }
        }

        fun reset() {
            state.set(0)
        }
    }
}

/** Avatartype: characters per piece of a long paste (16 KB per call). */
private const val PasteChunkLength = 8_000
/** Avatartype: after this many characters (128 KB), wait for the app before sending more. */
private const val PasteWaitAfter = 64_000
private const val PasteWaitTries = 5

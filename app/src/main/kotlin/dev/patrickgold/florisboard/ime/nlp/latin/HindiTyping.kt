/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.nlp.latin

import android.content.Context
import com.avatartype.latinime.HindiChoices
import com.avatartype.latinime.HindiScript
import com.avatartype.latinime.SuggestionEngine
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.lib.devtools.flogError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/**
 * Hindi script mode: the user types "namaste" and gets "नमस्ते" on space. [HindiScript] does the work, this class keeps it
 * loaded while the mode is used and remembers which words the user picks.
 */
class HindiTyping(
    private val context: Context,
    private val scope: CoroutineScope,
    private val choicesFile: () -> File,
) {
    companion object {
        private const val Model = "ime/dict/latinime/hindi.bin"

        // Longer than for a correction: a word left in Latin letters by mistake is worse than a short wait.
        private const val MaxWaitMs = 250L
    }

    private class Answer(val typed: String, val textBefore: String, val words: List<String>)

    private val loadGuard = Mutex()
    @Volatile
    private var script: HindiScript? = null
    private var isLoadFailed = false
    private val choices = HindiChoices()

    /** The latest answer for a word at the cursor. */
    @Volatile
    private var lastAnswer: Answer? = null

    /** The word whose Latin letters the user has just taken back. */
    @Volatile
    private var keptLatin: String? = null

    /** Never throws: without the model, words simply stay in Latin letters. */
    suspend fun load(): HindiScript? = script ?: loadGuard.withLock {
        if (script == null && !isLoadFailed) {
            withContext(Dispatchers.IO) {
                try {
                    val file = choicesFile()
                    if (file.isFile) choices.load(file.readText())
                } catch (e: IOException) {
                    flogError { "The Hindi choices can't be read: $e" }
                }
                try {
                    script = HindiScript.load(context.assets.open(Model).use { it.readBytes() })
                } catch (e: Exception) {
                    isLoadFailed = true
                    flogError { "The Hindi model can't be used: $e" }
                }
            }
        }
        script
    }

    /** What the word at the cursor can mean, or the next words if there is none. */
    suspend fun suggest(typed: String, textBefore: String, maxCount: Int, provider: SuggestionProvider): List<WordSuggestionCandidate> {
        val script = load() ?: return emptyList()
        return withContext(Dispatchers.Default) {
            if (typed.isBlank()) {
                script.nextWords(textBefore, maxCount).map { word ->
                    WordSuggestionCandidate(text = word, isEligibleForUserRemoval = false, sourceProvider = provider)
                }
            } else {
                val words = script.convert(typed, textBefore, choices.bonus(typed), maxCount, true)
                lastAnswer = Answer(typed, textBefore, words)
                val isReplaced = typed.lowercase() != keptLatin
                words.mapIndexed { index, word ->
                    WordSuggestionCandidate(
                        text = word,
                        confidence = (words.size - index).toDouble() / words.size,
                        isEligibleForAutoCommit = index == 0 && isReplaced,
                        isAutocorrection = index == 0 && isReplaced,
                        isEligibleForUserRemoval = false,
                        sourceProvider = provider,
                        typedLatin = typed,
                    )
                }
            }
        }
    }

    /** The Hindi word for [typed] now that the user goes on, or null if it stays as it is. Called on the main thread. */
    fun convert(typed: String, textBefore: String): String? {
        val script = script ?: return null
        if (!HindiScript.isConvertible(typed) || typed.lowercase() == keptLatin) return null
        keptLatin = null
        lastAnswer?.let { answer ->
            if (answer.typed == typed && answer.textBefore == textBefore) return answer.words.firstOrNull()
        }
        val pending = scope.async(Dispatchers.Default) { script.convert(typed, textBefore, choices.bonus(typed), 1, false) }
        return runBlocking { withTimeoutOrNull(MaxWaitMs) { pending.await() } }?.firstOrNull()
    }

    /** The user took a conversion back: this word stays in Latin letters. */
    fun keepLatin(typed: String) {
        keptLatin = typed.lowercase()
    }

    fun onPicked(typed: String, word: String) {
        val answer = lastAnswer
        choices.onPicked(typed, word, answer != null && answer.typed == typed && answer.words.firstOrNull() == word)
        lastAnswer = null
    }

    fun forgetChoices() {
        choices.clear()
        lastAnswer = null
    }

    fun saveChoices() {
        val content = choices.takeChanges() ?: return
        try {
            val file = choicesFile()
            file.parentFile?.mkdirs()
            SuggestionEngine.saveLearned(file, content)
        } catch (e: IOException) {
            flogError { "Could not save the Hindi choices: $e" }
        }
    }
}

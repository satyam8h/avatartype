/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): real word suggestions and spell checking from the AOSP LatinIME
 * engine with its English dictionary (replaces the empty placeholder and the demo spelling results);
 * timing hook for the Typing Lab;
 * Hinglish, names and modern words next to English.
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
import com.avatartype.latinime.SuggestionEngine
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.lab.TypingLab
import dev.patrickgold.florisboard.ime.nlp.SpellingProvider
import dev.patrickgold.florisboard.ime.nlp.SpellingResult
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.lib.devtools.flogDebug
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.florisboard.lib.devtools.flogInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.florisboard.lib.android.readText
import org.florisboard.lib.kotlin.guardedByLock
import java.io.File
import java.util.Locale

class LatinLanguageProvider(context: Context) : SpellingProvider, SuggestionProvider {
    companion object {
        // Default user ID used for all subtypes, unless otherwise specified.
        // See `ime/core/Subtype.kt` Line 210 and 211 for the default usage
        const val ProviderId = "org.florisboard.nlp.providers.latin"

        // Avatartype: the dictionaries ship in the APK assets and are copied out once per app build, because the
        // native engine memory-maps real files.
        private const val DictAssetDir = "ime/dict/latinime"
        private const val EnglishDict = "main_en"
        private const val HinglishDict = "hinglish"
        private const val HinglishSpellingsDict = "hinglish_spellings"
        private const val NamesDict = "names"
        private const val DictDirName = "latinime"
        private const val EngineLanguage = "en"
    }

    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()

    // Word list used by glide typing (unchanged from FlorisBoard).
    private val wordData = guardedByLock { mutableMapOf<String, Int>() }
    private val wordDataSerializer = MapSerializer(String.serializer(), Int.serializer())

    private val engineGuard = Mutex()
    private var engine: SuggestionEngine? = null
    private var engineLoadFailed = false

    override val providerId = ProviderId

    override suspend fun create() {
        // Nothing language-independent to set up.
    }

    override suspend fun preload(subtype: Subtype) {
        withContext(Dispatchers.IO) {
            wordData.withLock { wordData ->
                if (wordData.isEmpty()) {
                    // Here we use readText() because the test dictionary is a json dictionary
                    val rawData = appContext.assets.readText("ime/dict/data.json")
                    val jsonData = Json.decodeFromString(wordDataSerializer, rawData)
                    wordData.putAll(jsonData)
                }
            }
            getEngine(subtype)
        }
    }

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
            val files = copyDictionaries(listOf(EnglishDict, HinglishDict, HinglishSpellingsDict, NamesDict))
            val dictFile = files.getValue(EnglishDict)
            val opened = SuggestionEngine.open(
                dictFile, files[HinglishDict], files[HinglishSpellingsDict], files[NamesDict], Locale.ENGLISH
            )
            if (opened == null) {
                flogError { "Could not open dictionary ${dictFile.path}" }
            } else {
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
        val files = names.associateWith { File(dir, "$it-${BuildConfig.BUILD_COMMIT_HASH.take(10)}.dict") }
        // Remove the copies of older builds.
        dir.listFiles()?.forEach { file ->
            if (file !in files.values) {
                file.delete()
            }
        }
        for ((name, target) in files) {
            if (target.isFile && target.length() > 0) continue
            val tmp = File(dir, "${target.name}.tmp")
            appContext.assets.open("$DictAssetDir/$name.dict").use { input ->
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
        if (word.isBlank() || word.any { !it.isLetter() && it != '\'' && it != '’' && it != '-' }) {
            // Numbers, codes, emails etc. aren't spell checked.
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
        // No next-word predictions yet: the AOSP main dictionary has no word-pair data.
        if (composing.isBlank()) {
            return emptyList()
        }
        val engine = getEngine(subtype) ?: return emptyList()
        engine.setHinglishEnabled(prefs.suggestion.hinglishEnabled.get())
        val textBefore = if (content.localComposing.isValid) {
            content.text.substring(0, content.localComposing.start.coerceIn(0, content.text.length))
        } else {
            content.textBeforeSelection
        }
        val result = withContext(Dispatchers.Default) {
            TypingLab.timeEngine {
                engine.suggest(composing, textBefore, maxCandidateCount, !allowPossiblyOffensive)
            }
        }
        val count = result.candidates.size
        return result.candidates.mapIndexed { index, candidate ->
            WordSuggestionCandidate(
                text = candidate.word,
                confidence = (count - index).toDouble() / count,
                // Autocorrect comes in a later step; for now suggestions are only shown.
                isEligibleForAutoCommit = false,
                isEligibleForUserRemoval = false,
                sourceProvider = this@LatinLanguageProvider,
            )
        }
    }

    override suspend fun notifySuggestionAccepted(subtype: Subtype, candidate: SuggestionCandidate) {
        flogDebug { candidate.toString() }
    }

    override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        flogDebug { candidate.toString() }
    }

    override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        flogDebug { candidate.toString() }
        return false
    }

    override suspend fun getListOfWords(subtype: Subtype): List<String> {
        return wordData.withLock { it.keys.toList() }
    }

    override suspend fun getFrequencyForWord(subtype: Subtype, word: String): Double {
        return wordData.withLock { it.getOrDefault(word, 0) / 255.0 }
    }

    override suspend fun destroy() {
        engineGuard.withLock {
            engine?.close()
            engine = null
        }
    }
}

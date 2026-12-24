/*
 * Copyright (C) 2025 The FlorisBoard Contributors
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
 *
 * Modified by Avatartype (2026): rewritten for the swipe decoder in libnative/swipe.
 */

package dev.patrickgold.florisboard.ime.text.gestures

import android.content.Context
import com.avatartype.latinime.SwipePath
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.lab.SwipeCheck
import dev.patrickgold.florisboard.ime.lab.TypingLab
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboard
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns finished swipes into words: collects the points of a swipe from [GlideTypingGesture.Detector], asks the
 * suggestion engine what they mean, and types the best word. The other words show up as suggestions.
 */
class GlideTypingManager(context: Context) : GlideTypingGesture.Listener {
    companion object {
        private const val MAX_SUGGESTION_COUNT = 8
        private const val LETTER_COUNT = 26
    }

    private val prefs by FlorisPreferenceStore
    private val keyboardManager by context.keyboardManager()
    private val nlpManager by context.nlpManager()

    // Everything here runs on the main thread; only the engine's work is done elsewhere.
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    /** Two quick swipes have to become words in the right order. */
    private val wordGuard = Mutex()
    private var previewJob: Job? = null
    private var lastPreviewTime = 0L

    private var keyboard: TextKeyboard? = null
    private val points = mutableListOf<GlideTypingGesture.Detector.Position>()

    /** The keyboard that swipes are made on from now on. Its keys may still move after this. */
    fun setKeyboard(keyboard: TextKeyboard) {
        this.keyboard = keyboard
    }

    override fun onGlideAddPoint(point: GlideTypingGesture.Detector.Position) {
        points.add(point)
        val isPreviewDue = point.time - lastPreviewTime > prefs.glide.previewRefreshDelay.get()
        if (prefs.glide.showPreview.get() && isPreviewDue && previewJob?.isActive != true) {
            lastPreviewTime = point.time
            val path = pathOf(points) ?: return
            previewJob = scope.launch {
                val word = nlpManager.swipe(path, 1).firstOrNull() ?: return@launch
                nlpManager.suggestDirectly(listOf(WordSuggestionCandidate(keyboardManager.fixCase(word))))
            }
        }
    }

    override fun onGlideComplete(data: GlideTypingGesture.Detector.PointerData) {
        val liftedNs = System.nanoTime()
        val path = pathOf(points)
        reset()
        if (path == null) return
        scope.launch {
            wordGuard.withLock {
                val words = nlpManager.swipe(path, MAX_SUGGESTION_COUNT)
                if (words.isEmpty()) {
                    nlpManager.clearSuggestions()
                } else {
                    keyboardManager.commitGesture(words)
                    TypingLab.onSwipeDone(System.nanoTime() - liftedNs)
                }
                SwipeCheck.onSwiped(path, words)
            }
        }
    }

    override fun onGlideCancelled() {
        reset()
        nlpManager.clearSuggestions()
    }

    private fun reset() {
        points.clear()
        previewJob?.cancel()
        previewJob = null
        lastPreviewTime = 0L
    }

    /** The points measured on the area of the letter keys, as [SwipePath] wants them. */
    private fun pathOf(points: List<GlideTypingGesture.Detector.Position>): SwipePath? {
        if (points.isEmpty()) return null
        val keys = arrayOfNulls<TextKey>(LETTER_COUNT)
        for (key in keyboard?.keys() ?: return null) {
            val index = Character.toLowerCase(key.computedData.code) - 'a'.code
            if (index in keys.indices) keys[index] = key
        }
        val letters = keys.filterNotNull()
        val left = letters.minOfOrNull { it.touchBounds.left } ?: return null
        val top = letters.minOf { it.touchBounds.top }
        val width = letters.maxOf { it.touchBounds.right } - left
        val height = letters.maxOf { it.touchBounds.bottom } - top
        if (width <= 0f || height <= 0f) return null
        val start = points.first().time
        return SwipePath(
            FloatArray(points.size) { (points[it].x - left) / width },
            FloatArray(points.size) { (points[it].y - top) / height },
            FloatArray(points.size) { (points[it].time - start).toFloat() },
            // The middle of the key as it is seen; -1 for letters that this layout doesn't have.
            FloatArray(LETTER_COUNT) { index -> keys[index]?.let { (it.visibleBounds.center.x - left) / width } ?: -1f },
            FloatArray(LETTER_COUNT) { index -> keys[index]?.let { (it.visibleBounds.center.y - top) / height } ?: -1f },
        )
    }
}

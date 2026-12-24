/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.lab

import com.avatartype.latinime.SwipePath

/**
 * Hands swipes to the "Swipe check" screen. Finger paths say what was written, so they are only given away while that
 * screen is open and listening. Nothing is saved here. Main thread only.
 */
object SwipeCheck {
    /** Gets the path and the words found for it, the best first. Set only by the screen, and only during a check. */
    var listener: ((path: SwipePath, words: List<String>) -> Unit)? = null

    fun onSwiped(path: SwipePath, words: List<String>) {
        listener?.invoke(path, words)
    }
}

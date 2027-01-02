/*
 * Copyright (C) 2024-2025 The FlorisBoard Contributors
 *
 * Modified by Avatartype (2026): three fixed places with the best word in the middle, a tap always gives the word that
 * was touched, feedback on touch, longer hold to remove a word; snippets;
 * long words get smaller instead of being cut off.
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

package dev.patrickgold.florisboard.ime.smartbar

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.nlp.ClipboardSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SnippetSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.observeAsState
import org.florisboard.lib.compose.conditional
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggSpacer
import org.florisboard.lib.snygg.ui.SnyggText

val CandidatesRowScrollbarHeight = 2.dp

/** Holding a suggestion removes the word for good, so it takes longer than the long press of a key. */
private const val MinRemoveDelay = 700L

/** A word that is too long for its place gets smaller, down to this size. Only then it is cut off. */
private val MinWordSize = 12.sp

/** How far a long word may reach into the empty space the theme leaves on each side of it (8dp and more). */
private val ExtraWordSpace = 6.dp

private fun Modifier.widerBy(extra: Dp) = layout { measurable, constraints ->
    val side = extra.roundToPx()
    val width = constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = width + 2 * side, maxWidth = width + 2 * side))
    layout(width, placeable.height) { placeable.place(-side, 0) }
}

@Composable
fun CandidatesRow(modifier: Modifier = Modifier) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val nlpManager by context.nlpManager()
    val subtypeManager by context.subtypeManager()

    val displayMode by prefs.suggestion.displayMode.observeAsState()
    val candidates by nlpManager.activeCandidatesFlow.collectAsState()

    val onPick = { candidate: SuggestionCandidate -> keyboardManager.commitCandidate(candidate) }
    val onRemove = { candidate: SuggestionCandidate ->
        nlpManager.removeSuggestion(subtypeManager.activeSubtype, candidate)
    }

    if (displayMode == CandidatesDisplayMode.CLASSIC && candidates.all { it is WordSuggestionCandidate || it is SnippetSuggestionCandidate }) {
        // The places never move and stay there when they are empty, so a finger can aim at them. The best word is in the
        // middle, the second best on the left.
        SnyggRow(
            elementName = FlorisImeUi.SmartbarCandidatesRow.elementName,
            modifier = modifier.fillMaxSize(),
        ) {
            for ((place, n) in intArrayOf(1, 0, 2).withIndex()) {
                if (place > 0) {
                    if (candidates.size > 1) CandidateSpacer() else Spacer(Modifier.width(1.dp))
                }
                CandidateItem(
                    modifier = Modifier.fillMaxHeight().weight(1f),
                    candidate = candidates.getOrNull(n),
                    isFullWidth = true,
                    onPick = onPick,
                    onRemove = onRemove,
                    longPressDelay = prefs.keyboard.longPressDelay.get().toLong(),
                )
            }
        }
        return
    }

    SnyggRow(
        elementName = FlorisImeUi.SmartbarCandidatesRow.elementName,
        modifier = modifier
            .fillMaxSize()
            // Clips and emojis are shown one after another in the three-column mode too.
            .conditional(displayMode != CandidatesDisplayMode.DYNAMIC && candidates.size > 1) {
                florisHorizontalScroll(scrollbarHeight = CandidatesRowScrollbarHeight)
            },
        horizontalArrangement = if (candidates.size > 1) {
            Arrangement.Start
        } else {
            Arrangement.Center
        },
    ) {
        val candidateModifier = if (candidates.size == 1) {
            Modifier
                .fillMaxHeight()
                .weight(1f, fill = false)
        } else {
            Modifier
                .fillMaxHeight()
                .wrapContentWidth()
                .widthIn(max = 160.dp)
        }
        for ((n, candidate) in candidates.withIndex()) {
            if (n > 0) {
                CandidateSpacer()
            }
            CandidateItem(
                modifier = candidateModifier,
                candidate = candidate,
                isFullWidth = false,
                onPick = onPick,
                onRemove = onRemove,
                longPressDelay = prefs.keyboard.longPressDelay.get().toLong(),
            )
        }
    }
}

@Composable
private fun RowScope.CandidateSpacer() {
    SnyggSpacer(
        elementName = FlorisImeUi.SmartbarCandidateSpacer.elementName,
        modifier = Modifier
            .width(1.dp)
            .fillMaxHeight(0.6f)
            .align(Alignment.CenterVertically),
    )
}

/** One place in the bar; [candidate] is null if the place is empty at the moment. */
@Composable
private fun CandidateItem(
    candidate: SuggestionCandidate?,
    isFullWidth: Boolean,
    modifier: Modifier = Modifier,
    onPick: (SuggestionCandidate) -> Unit,
    onRemove: (SuggestionCandidate) -> Boolean,
    longPressDelay: Long,
) = with(LocalDensity.current) {
    val inputFeedbackController = LocalInputFeedbackController.current
    var isPressed by remember { mutableStateOf(false) }
    val currentCandidate by rememberUpdatedState(candidate)
    val currentOnPick by rememberUpdatedState(onPick)
    val currentOnRemove by rememberUpdatedState(onRemove)

    val elementName = if (candidate is ClipboardSuggestionCandidate) {
        FlorisImeUi.SmartbarCandidateClip
    } else {
        FlorisImeUi.SmartbarCandidateWord
    }.elementName
    val attributes = mapOf("auto-commit" to if (candidate?.isEligibleForAutoCommit == true) 1 else 0)
    val selector = if (isPressed) SnyggSelector.PRESSED else SnyggSelector.NONE

    SnyggRow(
        elementName = elementName,
        attributes = attributes,
        selector = selector,
        modifier = modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // New suggestions may arrive while the finger is down. What counts is the word it has touched.
                    val touched = currentCandidate ?: return@awaitEachGesture
                    isPressed = true
                    if (down.pressed != down.previousPressed) down.consume()
                    inputFeedbackController.keyPress()
                    var upOrCancel: PointerInputChange? = null
                    try {
                        try {
                            upOrCancel = if (touched.isEligibleForUserRemoval) {
                                withTimeout(longPressDelay.coerceAtLeast(MinRemoveDelay)) { waitForUpOrCancellation() }
                            } else {
                                waitForUpOrCancellation()
                            }
                            upOrCancel?.let { if (it.pressed != it.previousPressed) it.consume() }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            if (currentOnRemove(touched)) {
                                inputFeedbackController.keyLongPress()
                                isPressed = false
                            }
                            waitForUpOrCancellation()?.let { if (it.pressed != it.previousPressed) it.consume() }
                        }
                    } finally {
                        isPressed = false
                    }
                    if (upOrCancel != null) {
                        currentOnPick(touched)
                    }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (candidate == null) return@SnyggRow
        if (candidate.icon != null) {
            SnyggBox(
                elementName = "$elementName-icon",
                attributes = attributes,
                selector = selector,
            ) {
                SnyggIcon(imageVector = candidate.icon!!)
            }
        }
        SnyggColumn(
            modifier = if (isFullWidth) Modifier.weight(1f).widerBy(ExtraWordSpace) else Modifier,
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SnyggText(
                elementName = "$elementName-text",
                attributes = attributes,
                selector = selector,
                text = if (candidate is WordSuggestionCandidate && candidate.isTypedWord) {
                    "“${candidate.text}”"
                } else {
                    candidate.text.toString()
                },
                // Bold means: this will replace what was typed.
                fontWeight = if (candidate.isEligibleForAutoCommit) FontWeight.Bold else null,
                minFontSize = if (candidate is WordSuggestionCandidate) MinWordSize else TextUnit.Unspecified,
            )
            if (candidate.secondaryText != null) {
                SnyggText(
                    elementName = "$elementName-secondary-text",
                    attributes = attributes,
                    selector = selector,
                    text = candidate.secondaryText!!.toString(),
                )
            }
        }
    }
}

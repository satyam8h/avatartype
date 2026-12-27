/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.nlpManager
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

/** The bar while the keyboard listens: a microphone that moves with the voice, what was heard, and a button to finish. */
@Composable
fun VoiceRow(voiceTyping: VoiceTyping, state: VoiceTyping.State) {
    val context = LocalContext.current
    val nlpManager by context.nlpManager()
    val height = FlorisImeSizing.smartbarHeight
    var shown by remember { mutableStateOf("") }
    LaunchedEffect(state.text) {
        shown = if (state.text.isEmpty() || nlpManager.isHindiScriptOn()) state.text else voiceTyping.toLatin(state.text)
    }

    SnyggRow(
        elementName = FlorisImeUi.Smartbar.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clickable { voiceTyping.stop() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIconButton(
            elementName = FlorisImeUi.SmartbarActionKey.elementName,
            onClick = { voiceTyping.stop() },
            modifier = Modifier
                .sizeIn(maxHeight = height)
                .aspectRatio(1f)
                .graphicsLayer {
                    val size = 0.8f + 0.4f * state.level
                    scaleX = size
                    scaleY = size
                },
        ) {
            SnyggIcon(imageVector = Icons.Default.Mic)
        }
        SnyggText(
            elementName = FlorisImeUi.SmartbarCandidateWord.elementName,
            modifier = Modifier.weight(1f),
            text = when {
                // The newest words matter most, and the bar has only one line.
                shown.length > 42 -> "…${shown.takeLast(41)}"
                shown.isNotEmpty() -> shown
                state.isFinishing -> stringRes(R.string.voice__finishing)
                else -> stringRes(R.string.voice__listening)
            },
        )
        SnyggIconButton(
            elementName = FlorisImeUi.SmartbarActionKey.elementName,
            onClick = { voiceTyping.stop() },
            modifier = Modifier
                .sizeIn(maxHeight = height)
                .aspectRatio(1f),
        ) {
            SnyggIcon(imageVector = Icons.Default.Check)
        }
    }
}

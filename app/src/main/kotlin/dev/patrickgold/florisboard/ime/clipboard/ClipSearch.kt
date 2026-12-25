/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.clipboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

/**
 * Searching the clipboard history from the keyboard. While a search is on, the letter keys type into the search instead of
 * the app, and the suggestion bar shows the search and the clips that match. Picking one pastes it and ends the search.
 * The search text is kept only in memory and only while the search is on.
 */
object ClipSearch {
    private const val MAX_RESULTS = 3

    private val queryFlow = MutableStateFlow<String?>(null)
    /** The search, or null when no search is on. */
    val query: StateFlow<String?> get() = queryFlow

    val isActive: Boolean
        get() = queryFlow.value != null

    fun start() {
        queryFlow.value = ""
    }

    fun stop() {
        queryFlow.value = null
    }

    fun type(text: String) {
        val query = queryFlow.value ?: return
        queryFlow.value = query + text
    }

    fun deleteLast() {
        val query = queryFlow.value ?: return
        if (query.isEmpty()) return
        val cut = if (query.length >= 2 && Character.isLowSurrogate(query.last())) 2 else 1
        queryFlow.value = query.dropLast(cut)
    }

    /**
     * Text clips that contain every word of [query], upper and lower case alike, newest first. For a clip kept in a file
     * only its start is searched. Sensitive clips are never shown.
     */
    fun matches(history: ClipboardHistory, query: String, max: Int = MAX_RESULTS): List<ClipboardItem> {
        val words = query.lowercase().split(' ', '\n', '\t').filter { it.isNotEmpty() }
        return history.all.asSequence()
            .filter { it.type == ItemType.TEXT && !it.isSensitive && it.text != null }
            .filter { item -> words.isEmpty() || item.text!!.lowercase().let { text -> words.all { it in text } } }
            .take(max)
            .toList()
    }
}

/** The suggestion bar while a clip search is on: close, the search, and the clips that match. */
@Composable
fun ClipSearchRow(query: String) {
    val context = LocalContext.current
    val clipboardManager by context.clipboardManager()
    val history by clipboardManager.historyFlow.collectAsState()
    val results = remember(history, query) { ClipSearch.matches(history, query) }
    val height = FlorisImeSizing.smartbarHeight

    SnyggRow(
        elementName = FlorisImeUi.Smartbar.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIconButton(
            elementName = FlorisImeUi.SmartbarActionKey.elementName,
            onClick = { ClipSearch.stop() },
            modifier = Modifier
                .sizeIn(maxHeight = height)
                .aspectRatio(1f),
        ) {
            SnyggIcon(imageVector = Icons.Default.Close)
        }
        SnyggText(
            elementName = FlorisImeUi.SmartbarCandidateWord.elementName,
            modifier = Modifier.widthIn(max = 110.dp),
            text = if (query.isEmpty()) "Search clips" else "$query|",
        )
        Row(modifier = Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            if (results.isEmpty()) {
                SnyggText(elementName = FlorisImeUi.SmartbarCandidateClip.elementName, text = "No clip found")
            }
            for (item in results) {
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateClip.elementName,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            ClipSearch.stop()
                            clipboardManager.pasteItem(item)
                        },
                    text = item.text!!.take(60).replace('\n', ' ').trim(),
                )
            }
        }
    }
}

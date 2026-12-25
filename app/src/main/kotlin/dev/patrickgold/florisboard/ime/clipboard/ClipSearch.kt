/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.clipboard

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.florisboard.lib.android.showShortToastSync
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

/**
 * What the letter keys and the suggestion bar do with the clipboard. While one of the [Mode]s is on, the keys type into the
 * bar instead of the app:
 * - SEARCH: the bar shows the clips that match, picking one pastes it;
 * - SNIPPETS: the bar shows the names of the snippets (clips with a name), typing narrows them down;
 * - NAME: the bar takes the name for a clip, which makes it a snippet.
 * The typed text is kept only in memory and only while the mode is on.
 */
object ClipSearch {
    private const val MAX_RESULTS = 3
    private const val MAX_NAME_LENGTH = 30

    enum class Mode { SEARCH, SNIPPETS, NAME }

    /** [clip] is the clip that gets a name. */
    data class State(val mode: Mode, val text: String = "", val clip: ClipboardItem? = null)

    private val stateFlow = MutableStateFlow<State?>(null)
    /** Null when no mode is on and the keys type into the app. */
    val state: StateFlow<State?> get() = stateFlow

    val isActive: Boolean
        get() = stateFlow.value != null

    fun startSearch() {
        stateFlow.value = State(Mode.SEARCH)
    }

    fun startSnippets() {
        stateFlow.value = State(Mode.SNIPPETS)
    }

    fun startNaming(clip: ClipboardItem) {
        stateFlow.value = State(Mode.NAME, clip.snippetName.orEmpty(), clip)
    }

    fun stop() {
        stateFlow.value = null
    }

    fun type(text: String) {
        val state = stateFlow.value ?: return
        if (state.mode == Mode.NAME && state.text.length + text.length > MAX_NAME_LENGTH) return
        stateFlow.value = state.copy(text = state.text + text)
    }

    fun deleteLast() {
        val state = stateFlow.value ?: return
        if (state.text.isEmpty()) return
        val cut = if (state.text.length >= 2 && Character.isLowSurrogate(state.text.last())) 2 else 1
        stateFlow.value = state.copy(text = state.text.dropLast(cut))
    }

    /** The Enter key: pastes the first clip shown, or saves the name. */
    fun enter(context: Context, clipboardManager: ClipboardManager) {
        val state = stateFlow.value ?: return
        stop()
        if (state.mode == Mode.NAME) {
            val clip = state.clip ?: return
            val name = state.text.trim()
            if (name.isEmpty() && clip.snippetName == null) return
            clipboardManager.nameClip(clip, name)
            if (name.isEmpty()) {
                context.showShortToastSync(R.string.clip__name_removed)
            } else {
                context.showShortToastSync(R.string.clip__named, "name" to name)
            }
        } else {
            results(clipboardManager.currentHistory, state).firstOrNull()?.let { clipboardManager.pasteItem(it) }
        }
    }

    /** The clips the bar shows. */
    fun results(history: ClipboardHistory, state: State): List<ClipboardItem> = when (state.mode) {
        Mode.SEARCH -> matches(history, state.text)
        Mode.SNIPPETS -> snippets(history, state.text)
        Mode.NAME -> emptyList()
    }

    /**
     * Text clips that contain every word of [query] in their text or name, upper and lower case alike, newest first. For a
     * clip kept in a file only its start is searched. Sensitive clips are never shown.
     */
    private fun matches(history: ClipboardHistory, query: String): List<ClipboardItem> {
        val words = query.lowercase().split(' ', '\n', '\t').filter { it.isNotEmpty() }
        return history.all.asSequence()
            .filter { it.type == ItemType.TEXT && !it.isSensitive && it.text != null }
            .filter { item ->
                words.isEmpty() || (item.snippetName.orEmpty() + "\n" + item.text).lowercase()
                    .let { text -> words.all { it in text } }
            }
            .take(MAX_RESULTS)
            .toList()
    }

    /** All snippets whose name contains [query], those that start with it first, then by name. */
    private fun snippets(history: ClipboardHistory, query: String): List<ClipboardItem> {
        val wanted = query.trim()
        return history.all
            .filter { it.snippetName?.contains(wanted, ignoreCase = true) == true }
            .sortedWith(compareBy({ !it.snippetName!!.startsWith(wanted, ignoreCase = true) }, { it.snippetName!!.lowercase() }))
    }

    /** The snippet that is called exactly [word], upper and lower case alike. */
    fun snippetFor(history: ClipboardHistory, word: String): ClipboardItem? {
        if (word.isBlank()) return null
        return history.all.firstOrNull { it.snippetName.equals(word, ignoreCase = true) }
    }
}

/** The suggestion bar while one of the modes is on: close, what has been typed, and the clips or a button to save. */
@Composable
fun ClipSearchRow(state: ClipSearch.State) {
    val context = LocalContext.current
    val clipboardManager by context.clipboardManager()
    val history by clipboardManager.historyFlow.collectAsState()
    val results = remember(history, state) { ClipSearch.results(history, state) }
    val height = FlorisImeSizing.smartbarHeight
    val isNaming = state.mode == ClipSearch.Mode.NAME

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
            modifier = if (isNaming) Modifier.weight(1f) else Modifier.widthIn(max = 110.dp),
            text = when {
                state.text.isNotEmpty() -> "${state.text}|"
                isNaming -> stringRes(R.string.clip__type_a_name)
                state.mode == ClipSearch.Mode.SNIPPETS -> stringRes(R.string.quick_action__snippets)
                else -> stringRes(R.string.clip__search)
            },
        )
        if (isNaming) {
            SnyggIconButton(
                elementName = FlorisImeUi.SmartbarActionKey.elementName,
                onClick = { ClipSearch.enter(context, clipboardManager) },
                modifier = Modifier
                    .sizeIn(maxHeight = height)
                    .aspectRatio(1f),
            ) {
                SnyggIcon(imageVector = Icons.Default.Check)
            }
            return@SnyggRow
        }
        val isSnippets = state.mode == ClipSearch.Mode.SNIPPETS
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(if (isSnippets) Modifier.florisHorizontalScroll() else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (results.isEmpty()) {
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateClip.elementName,
                    text = stringRes(if (isSnippets) R.string.clip__no_snippet_found else R.string.clip__no_clip_found),
                )
            }
            for (item in results) {
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateClip.elementName,
                    modifier = (if (isSnippets) Modifier.widthIn(max = 160.dp) else Modifier.weight(1f))
                        .clickable {
                            ClipSearch.stop()
                            clipboardManager.pasteItem(item)
                        },
                    text = if (isSnippets) item.snippetName!! else item.text!!.take(60).replace('\n', ' ').trim(),
                )
            }
        }
    }
}

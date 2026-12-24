/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.devtools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.avatartype.latinime.SwipePath
import dev.patrickgold.florisboard.ime.lab.SwipeCheck
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.InputMethodUtils
import org.florisboard.lib.android.showLongToastSync
import java.util.Locale

// Everyday messages, written for this check and not part of any word list or test.
private val Sentences = listOf(
    "kal subah jaldi uthna hai yaar",
    "are you coming to the party tonight",
    "mujhe thoda time chahiye abhi",
    "please bring some water and snacks",
    "bhai mera charger wapas kar dena",
    "this place looks really beautiful at night",
    "aaj khane mein kya bana hai",
    "she will call you after the class",
    "tum log kitne baje tak pahunchoge",
    "sorry about the delay we are almost there",
)

/** One word to swipe, with the words of its sentence before it. */
private class Task(val word: String, val before: String)

private val Tasks = Sentences.flatMap { sentence ->
    val words = sentence.split(" ")
    words.mapIndexed { index, word -> Task(word, words.take(index).joinToString(" ")) }
}

private class Swipe(val task: Task, val path: SwipePath, val words: List<String>) {
    /** Place of the right word, from 0, or -1. */
    val place: Int = words.indexOfFirst { it.equals(task.word, ignoreCase = true) }

    /** As tools/swipe/SwipeTest reads it, then what the app made of it. */
    fun asLine(): String = "${task.word}\t${task.before}\t${path.asText()}\t${words.joinToString(",")}"
}

private fun List<Swipe>.share(isRight: (Swipe) -> Boolean): String =
    String.format(Locale.ROOT, "%.0f%%", 100.0 * count(isRight) / size)

private fun List<Swipe>.summary(): String =
    "$size words: right word first ${share { it.place == 0 }}, among the first four ${share { it.place in 0..3 }}"

private fun List<Swipe>.asText(): String = buildString {
    appendLine("# Swipe check. ${summary()}")
    appendLine("# keys ${this@asText.first().path.keysAsText()}")
    this@asText.forEach { appendLine(it.asLine()) }
}

/** The last finished check, kept while the app is running. */
private var lastResult: List<Swipe> = emptyList()

@Composable
fun SwipeCheckScreen() = FlorisScreen {
    title = "Swipe check"

    val context = LocalContext.current
    var number by remember { mutableIntStateOf(-1) }
    val swipes = remember { mutableListOf<Swipe>() }
    var result by remember { mutableStateOf(lastResult) }
    var textField by remember { mutableStateOf<EditText?>(null) }

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val isSaved = runCatching {
            checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(result.asText().toByteArray()) }
        }.isSuccess
        context.showLongToastSync(if (isSaved) "Saved" else "Could not save the file")
    }

    /** The field always holds the right words so far, so that one wrong word doesn't mislead the next swipe. */
    fun show(task: Int) {
        number = task
        val text = Tasks[task].before.let { if (it.isEmpty()) "" else "$it " }
        // After the swiped word has arrived in the field.
        textField?.postDelayed({
            textField?.setText(text)
            textField?.setSelection(text.length)
        }, 100)
    }

    fun finish() {
        SwipeCheck.listener = null
        number = -1
        if (swipes.isNotEmpty()) {
            lastResult = swipes.toList()
            result = lastResult
        }
        textField?.let {
            it.setText("")
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
        }
    }

    fun start() {
        swipes.clear()
        SwipeCheck.listener = { path, words ->
            // Not what is swiped in another window meanwhile.
            if (number >= 0 && textField?.hasWindowFocus() == true) {
                swipes.add(Swipe(Tasks[number], path, words))
                if (number + 1 < Tasks.size) show(number + 1) else finish()
            }
        }
        show(0)
        textField?.let {
            // The screen unlocks it only when it is drawn again, and a locked field can't get the focus.
            it.isEnabled = true
            it.requestFocus()
            it.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(it, 0) }
        }
    }

    content {
        DisposableEffect(Unit) {
            onDispose { SwipeCheck.listener = null }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (number < 0) {
                Text(
                    "Swipe ${Tasks.size} words the way you normally would, half of them Hinglish. The next word comes by " +
                        "itself, also after a wrong one, so don't correct anything. Only if your finger slipped, tap Again.",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { start() }) { Text("Start check") }
                    OutlinedButton(onClick = { InputMethodUtils.showImePicker(context) }) { Text("Choose keyboard") }
                }
            } else {
                Text("${number + 1} of ${Tasks.size}", style = MaterialTheme.typography.bodySmall)
                Text(Tasks[number].word, style = MaterialTheme.typography.headlineMedium)
                val last = swipes.lastOrNull()
                Text(
                    if (last == null) "Swipe this word" else "Last one: ${last.task.word}, read as ${last.words.firstOrNull() ?: "nothing"}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { viewContext ->
                    EditText(viewContext).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                        // Learning these sentences would make the second check easier than the first.
                        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        textField = this
                    }
                },
                update = {
                    it.setTextColor(textColor)
                    it.isEnabled = number >= 0
                },
            )

            if (number >= 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        enabled = number > 0,
                        onClick = {
                            swipes.removeAt(swipes.lastIndex)
                            show(number - 1)
                        },
                    ) { Text("Again") }
                    OutlinedButton(onClick = { finish() }) { Text("Stop") }
                }
            } else if (result.isNotEmpty()) {
                HorizontalDivider()
                Text("Result", style = MaterialTheme.typography.titleMedium)
                Text(result.summary())
                val wrong = result.filter { it.place != 0 }
                if (wrong.isNotEmpty()) {
                    Text(
                        wrong.joinToString("\n") { "${it.task.word} -> ${it.words.take(4).joinToString(", ").ifEmpty { "(nothing)" }}" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    "The file holds the finger paths of these words and the words Avatartype found, which can include words it " +
                        "has learned from you. It stays on this phone unless you share it.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { saveFile.launch("swipe-check.txt") }) { Text("Save file") }
                    OutlinedButton(onClick = { context.copySwipes(result.asText()) }) { Text("Copy") }
                }
            }
        }
    }
}

private fun Context.copySwipes(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Swipe check", text))
    showLongToastSync("Copied")
}

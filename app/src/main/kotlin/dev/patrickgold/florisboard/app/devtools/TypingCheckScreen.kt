/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.devtools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.avatartype.latinime.TypingCheck
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.lab.CorrectionList
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.InputMethodUtils
import dev.patrickgold.jetpref.datastore.model.observeAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.android.showLongToastSync
import java.util.Locale

// Everyday messages, written for this test and not part of any word list or scoreboard.
private val Sentences = listOf(
    "sorry yaar kal raat phone silent pe tha",
    "can we move the meeting to after lunch",
    "mummy ne bola hai ki doodh lete aana",
    "I left my umbrella in your car yesterday",
    "tumhare paas physics ke notes hain kya",
    "the shop was closed so I ordered it online",
    "bas paanch minute mein pahunch raha hoon",
    "let me know when you get off the bus",
    "is baar hum log pahaad ghumne jayenge",
    "my phone battery dies before the evening",
    "usse bolna ki shaam ko mujhe call kare",
    "that was the funniest video I have seen all week",
    "aaj bahut garmi hai bahar mat nikalna",
    "please keep the keys under the flower pot",
    "exam ke baad sab milke khana khane chalenge",
    "do you still have the receipt for the shoes",
)

private class CheckResult(val keyboard: String, val words: Int, val mistakes: List<Array<String>>, val wordsPerMinute: Double) {
    fun asText(): String {
        val list = mistakes.joinToString("\n") { (wanted, typed) ->
            "${wanted.ifEmpty { "(nothing)" }} -> ${typed.ifEmpty { "(missing)" }}"
        }
        return "$keyboard: ${mistakes.size} of $words words wrong, " +
            String.format(Locale.ROOT, "%.0f words per minute", wordsPerMinute) + if (list.isEmpty()) "" else "\n$list"
    }
}

/** Kept while the app is running, so that several keyboards can be compared. */
private val results = mutableListOf<CheckResult>()

@Composable
fun TypingCheckScreen() = FlorisScreen {
    title = "Typing check"

    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isListKept by prefs.correction.keepCorrectionList.observeAsState()
    val corrections by CorrectionList.entries.collectAsState()
    var number by remember { mutableIntStateOf(-1) }
    var resultCount by remember { mutableIntStateOf(results.size) }
    val typed = remember { mutableListOf<String>() }
    // Time from the first to the last letter of each sentence, so that reading doesn't count.
    val time = remember { LongArray(3) } // first change, last change, sum
    var textField by remember { mutableStateOf<EditText?>(null) }

    LaunchedEffect(Unit) { CorrectionList.load(context.applicationContext) }

    fun startSentence(n: Int) {
        number = n
        time[0] = 0
        textField?.setText("")
        time[0] = 0
    }

    fun nextSentence() {
        val field = textField ?: return
        if (field.text.isBlank()) return
        typed.add(field.text.toString())
        if (time[0] > 0) time[2] += time[1] - time[0]
        if (number + 1 < Sentences.size) {
            startSentence(number + 1)
        } else {
            val mistakes = Sentences.zip(typed).flatMap { (wanted, got) -> TypingCheck.mistakes(wanted, got) }
            val minutes = time[2] / 60_000.0
            results.add(
                CheckResult(
                    keyboard = context.keyboardName(),
                    words = Sentences.sumOf { TypingCheck.words(it).size },
                    mistakes = mistakes,
                    wordsPerMinute = if (minutes > 0) typed.sumOf { it.length } / 5.0 / minutes else 0.0,
                )
            )
            resultCount = results.size
            startSentence(-1)
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        }
    }

    content {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (number < 0) {
                Text(
                    "Type ${Sentences.size} short sentences at your normal speed. Don't go back to fix mistakes, but use " +
                        "suggestions as you like. Then choose another keyboard, such as Gboard, and do it again.",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        typed.clear()
                        time[2] = 0
                        startSentence(0)
                        textField?.let {
                            // The screen unlocks it only when it is drawn again, and a locked field can't get the focus.
                            it.isEnabled = true
                            it.requestFocus()
                            it.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(it, 0) }
                        }
                    }) { Text("Start check") }
                    OutlinedButton(onClick = { InputMethodUtils.showImePicker(context) }) { Text("Choose keyboard") }
                }
            } else {
                Text("${number + 1} of ${Sentences.size}", style = MaterialTheme.typography.bodySmall)
                Text(Sentences[number], style = MaterialTheme.typography.titleMedium)
            }

            val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { viewContext ->
                    EditText(viewContext).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        // No keyboard may learn these sentences, or the second try would be easier than the first.
                        imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                            override fun afterTextChanged(s: Editable?) {
                                time[1] = SystemClock.elapsedRealtime()
                                if (time[0] == 0L) time[0] = time[1]
                            }
                        })
                        textField = this
                    }
                },
                update = {
                    it.setTextColor(textColor)
                    it.isEnabled = number >= 0
                    it.setOnEditorActionListener { _, _, _ -> nextSentence(); true }
                },
            )
            if (number >= 0) {
                Button(onClick = { nextSentence() }) { Text(if (number + 1 < Sentences.size) "Next" else "Finish") }
            }

            if (number < 0 && resultCount > 0) {
                HorizontalDivider()
                Text("Results", style = MaterialTheme.typography.titleMedium)
                results.take(resultCount).forEach { Text(it.asText()) }
                OutlinedButton(onClick = { context.copy(results.joinToString("\n\n") { it.asText() }) }) { Text("Copy results") }
            }

            if (number < 0) {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep a list of corrections", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Remembers each word autocorrect has changed, without the text around it. Only on this phone, " +
                                "never in password fields or incognito mode. Off unless you switch it on.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = isListKept,
                        onCheckedChange = { scope.launch { prefs.correction.keepCorrectionList.set(it) } },
                    )
                }
                if (corrections.isNotEmpty()) {
                    Text("${corrections.size} corrections, ${corrections.count { it.isTakenBack }} taken back")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { context.copy(CorrectionList.asText(corrections)) }) { Text("Copy list") }
                        OutlinedButton(onClick = { CorrectionList.clear(context.applicationContext) }) { Text("Delete list") }
                    }
                    Text(CorrectionList.asText(corrections.takeLast(40).reversed()), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun Context.keyboardName(): String {
    val id = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
    return getSystemService(InputMethodManager::class.java).enabledInputMethodList
        .firstOrNull { it.id == id }?.loadLabel(packageManager)?.toString() ?: id.substringBefore('/')
}

private fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Typing check", text))
    showLongToastSync("Copied")
}

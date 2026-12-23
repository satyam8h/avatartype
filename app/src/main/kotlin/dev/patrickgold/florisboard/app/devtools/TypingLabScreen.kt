/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.devtools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.patrickgold.florisboard.ime.lab.TypingLab
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import org.florisboard.lib.android.showLongToastSync

private const val TestText = "please call me kal subah because mujhe jaldi uthna hai and the train leaves at seven"

@Composable
fun TypingLabScreen() = FlorisScreen {
    title = "Typing Lab"

    val context = LocalContext.current
    val isRecording by TypingLab.isRecording.collectAsState()
    val result by TypingLab.result.collectAsState()
    val earlier = remember(result) { TypingLab.earlierResults(context) }
    // A plain Android text field: it does less work per letter than a Compose one, and it shares the main thread
    // with the keyboard here, so its work would show up in the results.
    var textField by remember { mutableStateOf<EditText?>(null) }

    content {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isRecording) {
                    Button(onClick = {
                        TypingLab.stop(context)
                        textField?.let { view ->
                            view.clearFocus()
                            context.inputMethodManager().hideSoftInputFromWindow(view.windowToken, 0)
                        }
                    }) {
                        Text("Stop and show results")
                    }
                } else {
                    Button(onClick = {
                        TypingLab.start()
                        textField?.let { view ->
                            view.setText("")
                            view.requestFocus()
                            context.inputMethodManager().showSoftInput(view, 0)
                        }
                    }) {
                        Text("Start")
                    }
                    result?.let { current ->
                        OutlinedButton(onClick = { context.copy(current.asText()) }) {
                            Text("Copy results")
                        }
                    }
                }
            }
            Text(
                text = if (isRecording) {
                    "Type this at your normal speed, or go and type in any other app and come back:"
                } else {
                    "Press Start, then type this at your normal speed:"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(text = TestText, style = MaterialTheme.typography.titleMedium)

            val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp),
                factory = { viewContext ->
                    EditText(viewContext).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                        gravity = Gravity.TOP or Gravity.START
                        minLines = 2
                        textField = this
                    }
                },
                update = { it.setTextColor(textColor) },
            )

            result?.let { current ->
                if (!TypingLab.isKeyboardRunning()) {
                    Text("Nothing was measured: Avatartype isn't the active keyboard. Switch to it and try again.")
                }
                Text(text = current.title, style = MaterialTheme.typography.titleMedium)
                current.rows.forEach { row ->
                    Column {
                        Text(text = row.label, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = row.value,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Text(
                    text = "Typical is the middle value. Slow means 95% were faster. The touch sensor and the screen " +
                        "add a little time of their own, which no app can measure.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Text(
                text = "Only times are recorded, never what you type. Results stay on this phone.",
                style = MaterialTheme.typography.bodySmall,
            )

            val older = if (result != null) earlier.drop(1) else earlier
            if (!isRecording && older.isNotEmpty()) {
                HorizontalDivider()
                Text(text = "Earlier results", style = MaterialTheme.typography.titleMedium)
                older.forEach { Text(text = it, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { context.copy(earlier.joinToString("\n\n")) }) {
                        Text("Copy all")
                    }
                }
            }
        }
    }
}

private fun Context.inputMethodManager() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

private fun Context.copy(text: String) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Typing Lab", text))
    showLongToastSync("Results copied")
}

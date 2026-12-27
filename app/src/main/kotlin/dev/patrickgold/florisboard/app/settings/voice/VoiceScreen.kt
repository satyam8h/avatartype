/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.app.settings.voice

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.avatartype.voice.VoiceEngine
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.voice.VoicePack
import dev.patrickgold.florisboard.ime.voice.VoiceTyping
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.voiceTyping
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.compose.stringRes
import java.util.Locale

/** Sets up voice typing step by step: the voice pack, the microphone, a field to try it. */
@Composable
fun VoiceScreen() = FlorisScreen {
    title = stringRes(R.string.settings__voice__title)

    content {
        val context = LocalContext.current
        val voiceTyping by context.voiceTyping()
        val isInstalled by VoicePack.isInstalled.collectAsState()
        var isAllowed by remember { mutableStateOf(voiceTyping.hasPermission()) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            VoicePack.refresh(context)
            isAllowed = voiceTyping.hasPermission()
        }

        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text = stringRes(R.string.settings__voice__about))
            if (!remember { VoiceEngine.isSupported() }) {
                Text(text = stringRes(R.string.settings__voice__unsupported), color = MaterialTheme.colorScheme.error)
                return@Column
            }
            Pack(voiceTyping, isInstalled == true)
            Microphone(isAllowed) { isAllowed = it }
            if (isInstalled == true && isAllowed) Try(voiceTyping)
            Text(
                text = stringRes(R.string.settings__voice__credit),
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text = text, modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Pack(voiceTyping: VoiceTyping, isInstalled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isBusy = true
        error = null
        scope.launch {
            voiceTyping.closeEngine()
            error = VoicePack.install(context, uri).exceptionOrNull()?.let { it.message ?: it.toString() }
            isBusy = false
        }
    }

    Heading(stringRes(R.string.settings__voice__step_pack))
    Text(
        text = when {
            isBusy -> stringRes(R.string.settings__voice__pack_copying)
            isInstalled -> stringRes(
                R.string.settings__voice__pack_installed, "size" to VoicePack.file(context).length() / 1_000_000,
            )
            else -> stringRes(R.string.settings__voice__pack_missing)
        },
    )
    error?.let {
        Text(text = stringRes(R.string.settings__voice__pack_failed, "reason" to it), color = MaterialTheme.colorScheme.error)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isInstalled) {
            // Any type: phones don't know this kind of file.
            Button(onClick = { picker.launch("*/*") }, enabled = !isBusy) {
                Text(text = stringRes(R.string.settings__voice__pack_choose))
            }
        } else {
            TextButton(
                onClick = {
                    scope.launch {
                        voiceTyping.cancel()
                        voiceTyping.closeEngine()
                        VoicePack.remove(context)
                    }
                },
                enabled = !isBusy,
            ) {
                Text(text = stringRes(R.string.settings__voice__pack_remove))
            }
        }
    }
}

@Composable
private fun Microphone(isAllowed: Boolean, onResult: (Boolean) -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)

    Heading(stringRes(R.string.settings__voice__step_microphone))
    if (isAllowed) {
        Text(text = stringRes(R.string.settings__voice__microphone_allowed))
        return
    }
    Text(text = stringRes(R.string.settings__voice__microphone_missing))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { request.launch(Manifest.permission.RECORD_AUDIO) }) {
            Text(text = stringRes(R.string.settings__voice__microphone_allow))
        }
        OutlinedButton(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                )
            },
        ) {
            Text(text = stringRes(R.string.settings__voice__app_settings))
        }
    }
}

@Composable
private fun Try(voiceTyping: VoiceTyping) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var speed by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var isMeasuring by remember { mutableStateOf(false) }

    Heading(stringRes(R.string.settings__voice__step_try))
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(text = stringRes(R.string.settings__voice__try_hint)) },
        minLines = 3,
    )
    OutlinedButton(
        onClick = {
            isMeasuring = true
            scope.launch {
                speed = runCatching { measure(voiceTyping) }.getOrNull()
                isMeasuring = false
            }
        },
        enabled = !isMeasuring,
    ) {
        Text(text = stringRes(R.string.settings__voice__speed_button))
    }
    speed?.let { (open, listen) ->
        Text(
            text = stringRes(
                R.string.settings__voice__speed_result,
                "seconds" to String.format(Locale.ROOT, "%.2f", listen),
                "open" to String.format(Locale.ROOT, "%.2f", open),
                "threads" to VoiceTyping.threads,
            ),
        )
    }
}

/** Seconds for opening the pack and for five seconds of sound. The network takes the same time whatever the sound is. */
private suspend fun measure(voiceTyping: VoiceTyping): Pair<Double, Double> = withContext(Dispatchers.Default) {
    voiceTyping.closeEngine()
    val start = System.nanoTime()
    val engine = voiceTyping.openEngine()
    val opened = System.nanoTime()
    val sound = ShortArray(VoiceEngine.SAMPLE_RATE * 5) { i -> (((i * 7919) % 2001) - 1000).toShort() }
    val rounds = 3
    repeat(rounds) { engine.listen(sound, sound.size, FloatArray(1)) }
    val end = System.nanoTime()
    (opened - start) / 1e9 to (end - opened) / 1e9 / rounds
}

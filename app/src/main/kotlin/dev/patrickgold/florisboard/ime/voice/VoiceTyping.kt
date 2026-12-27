/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import com.avatartype.latinime.HindiToLatin
import com.avatartype.voice.VoiceEngine
import com.avatartype.voice.VoiceSession
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisAppActivity
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.lib.devtools.flogError
import dev.patrickgold.florisboard.nlpManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.showLongToastSync
import org.florisboard.lib.android.showShortToastSync
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Voice typing: records while the bar shows it, turns speech into text on the phone and types every finished phrase. Sound is
 * only kept in memory until its phrase is typed; nothing is saved or sent.
 */
class VoiceTyping(private val context: Context) {
    companion object {
        /** Recording stops by itself when nobody has said anything for this long. */
        private const val MaxSilenceSeconds = 15f

        /** The model stays ready for the next message, then its 100 MB of memory are given back. */
        private const val KeepReadyMs = 60_000L
        private const val Table = "ime/dict/latinime/hindi_latin.tsv"

        /** The number of cores that are as fast as the fastest one, at least 2: a slow core makes all others wait. */
        val threads: Int by lazy {
            val speeds = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
                runCatching {
                    File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toInt()
                }.getOrNull()
            }
            val fastest = speeds.maxOrNull() ?: return@lazy 2
            speeds.count { it > fastest * 0.85 }.coerceIn(2, 4)
        }
    }

    /** @property text what the current phrase looks like so far */
    data class State(val text: String = "", val level: Float = 0f, val isFinishing: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val editorInstance by context.editorInstance()
    private val nlpManager by context.nlpManager()

    private val _state = MutableStateFlow<State?>(null)
    val state = _state.asStateFlow()
    val isListening get() = _state.value != null

    private val engineGuard = Mutex()
    private var engine: VoiceEngine? = null
    private var closing: Job? = null

    /** From the tap on the mic until the last phrase is typed. */
    private class Dictation {
        @Volatile
        var isStopping = false
        var job: Job? = null
    }

    /** Where the sound comes from. */
    private interface Sound {
        /** Waits until [piece] is full. Returns the number of samples, or less than 0 if there is no sound anymore. */
        fun read(piece: ShortArray): Int
        fun close()
    }

    private var dictation: Dictation? = null
    private val latin by lazy { HindiToLatin(context.assets.open(Table).use { it.readBytes() }) }

    val isUsable: Boolean get() = VoiceEngine.isSupported() && VoicePack.refresh(context)

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The mic key. Called on the main thread. */
    fun toggle() {
        if (isListening) {
            stop()
        } else if (!isUsable || !hasPermission()) {
            // The settings explain what is missing. A keyboard can't ask for the microphone itself.
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("ui://florisboard/settings/voice")).apply {
                setClass(context, FlorisAppActivity::class.java)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } else if (!editorInstance.isVoiceAllowed) {
            context.showShortToastSync(R.string.voice__not_here)
        } else {
            start()
        }
    }

    /** Types what was said so far and ends. */
    fun stop() {
        dictation?.isStopping = true
        _state.value = _state.value?.copy(isFinishing = true)
    }

    /** Ends without typing anything more, because the field is gone. */
    fun cancel() {
        dictation?.isStopping = true
        dictation?.job?.cancel()
        dictation = null
        _state.value = null
    }

    /**
     * Another key was pressed: whoever types has stopped speaking. What the bar shows is typed at once, before the key, and
     * the rest is dropped, because it would land in the middle of the typing.
     *
     * @return whether the key has done its work: backspace only takes away the words in the bar
     */
    fun endForKey(isDelete: Boolean): Boolean {
        val text = _state.value?.text.orEmpty()
        cancel()
        if (text.isEmpty()) return false
        // The table was loaded when the bar showed the words.
        if (!isDelete) editorInstance.commitVoice(if (nlpManager.isHindiScriptOn()) text else latin.convert(text))
        return isDelete
    }

    private suspend fun type(text: String, by: Dictation) {
        val written = if (nlpManager.isHindiScriptOn()) text else toLatin(text)
        withContext(Dispatchers.Main) {
            // Checked here, on the thread on which fields change: the words must not end up in the next field.
            if (dictation !== by) return@withContext
            editorInstance.commitVoice(written)
            _state.value = _state.value?.copy(text = "")
        }
    }

    suspend fun toLatin(text: String): String = withContext(Dispatchers.IO) { latin.convert(text) }

    private fun start() {
        val current = Dictation()
        dictation = current
        _state.value = State()
        current.job = scope.launch {
            val phrases = ArrayDeque<String>()
            var ear: VoiceEngine? = null
            val session = VoiceSession(
                { samples, count, silence -> if (isActive) ear?.listen(samples, count, silence) else null },
                object : VoiceSession.Listener {
                    override fun onPhraseSoFar(text: String) {
                        if (isActive) _state.update { it?.copy(text = text) }
                    }

                    override fun onPhrase(text: String) {
                        phrases.add(text)
                    }
                },
            )
            // Recording begins before the model is ready, so the first word isn't lost.
            val recorder = testRecording() ?: startRecording()
            if (recorder == null) {
                if (isActive) _state.value = null
                context.showLongToastSync(R.string.voice__no_microphone)
                return@launch
            }
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).build()
            val audioManager = context.getSystemService(AudioManager::class.java)
            // Music pauses, or it would be heard as well.
            audioManager?.requestAudioFocus(focus)
            val recording = thread(name = "voice-recorder", priority = Thread.MAX_PRIORITY) {
                val piece = ShortArray(VoiceEngine.SAMPLE_RATE / 20)
                while (!current.isStopping) {
                    val n = recorder.read(piece)
                    if (n < 0) break
                    session.add(piece, n)
                    val level = session.level()
                    if (!current.isStopping) _state.update { it?.copy(level = level) }
                }
                // From here on the microphone is off, however long the last phrase takes.
                recorder.close()
                audioManager?.abandonAudioFocusRequest(focus)
            }
            try {
                ear = openEngine()
                while (isActive && !current.isStopping) {
                    if (!session.step()) delay(60)
                    while (phrases.isNotEmpty()) type(phrases.removeFirst(), current)
                    if (session.secondsOfSilence() > MaxSilenceSeconds || !recording.isAlive) current.isStopping = true
                }
                _state.update { it?.copy(isFinishing = true, level = 0f) }
                recording.join(1000)
                if (isActive) session.finish()
                while (isActive && phrases.isNotEmpty()) type(phrases.removeFirst(), current)
            } catch (e: IOException) {
                flogError { "The voice pack can't be used: $e" }
                context.showLongToastSync(R.string.voice__pack_broken)
            } finally {
                current.isStopping = true
                withContext(NonCancellable + Dispatchers.Main) {
                    if (dictation === current) {
                        dictation = null
                        _state.value = null
                    }
                }
                closeEngineLater()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRecording(): Sound? {
        val rate = VoiceEngine.SAMPLE_RATE
        val size = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (size <= 0) return null
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(size, rate * 2),
            )
        } catch (e: Exception) {
            flogError { "The microphone can't be used: $e" }
            return null
        }
        if (recorder.state == AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.startRecording() }
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                return object : Sound {
                    override fun read(piece: ShortArray) = recorder.read(piece, 0, piece.size)

                    override fun close() {
                        runCatching { recorder.stop() }
                        recorder.release()
                    }
                }
            }
        }
        recorder.release()
        return null
    }

    /**
     * For the emulator test, which has no microphone: plays a recording that the test has put next to the voice pack, then
     * silence. Only in dev builds.
     */
    private fun testRecording(): Sound? {
        if (BuildConfig.BUILD_TYPE == "release") return null
        val file = File(VoicePack.file(context).parentFile, "test.raw").takeIf { it.isFile } ?: return null
        val samples = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return object : Sound {
            override fun read(piece: ShortArray): Int {
                Thread.sleep(piece.size * 1000L / VoiceEngine.SAMPLE_RATE)
                val n = minOf(piece.size, samples.remaining())
                samples.get(piece, 0, n)
                piece.fill(0, n)
                return piece.size
            }

            override fun close() {}
        }
    }

    suspend fun openEngine(): VoiceEngine = engineGuard.withLock {
        closing?.cancel()
        engine ?: withContext(Dispatchers.IO) { VoiceEngine.open(VoicePack.file(context), threads) }.also { engine = it }
    }

    private fun closeEngineLater() {
        closing?.cancel()
        closing = scope.launch {
            delay(KeepReadyMs)
            closeEngine()
        }
    }

    /** Before the pack changes, or when the phone needs memory. */
    suspend fun closeEngine() = withContext(Dispatchers.IO) {
        engineGuard.withLock {
            if (!isListening) {
                engine?.close()
                engine = null
            }
        }
    }
}

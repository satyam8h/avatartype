/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.lab

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.Window
import dev.patrickgold.florisboard.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Measures how fast the keyboard reacts on this device, because the emulator can't tell.
 *
 * Only times are recorded, and only between [start] and [stop]. Which keys were pressed is never looked at, so
 * nothing that was typed can end up in a result. Outside a recording every hook costs one volatile read.
 */
object TypingLab {
    /** One line of a result. */
    data class Row(val label: String, val value: String)

    data class Result(val title: String, val rows: List<Row>) {
        fun asText(): String = buildString {
            appendLine(title)
            rows.forEach { appendLine("${it.label}: ${it.value}") }
        }.trimEnd()
    }

    private class PendingTap(val touchNs: Long, val handledNs: Long)

    private const val MaxSamples = 20_000
    private const val MaxKeptResults = 10
    private const val NsPerMs = 1_000_000L
    private const val Separator = "\n\n"

    /** A key press that has no frame after this time didn't change anything on the screen. */
    private const val PendingTapTimeoutNs = 1_000 * NsPerMs

    private val lock = Any()
    private val pendingTaps = ArrayDeque<PendingTap>()
    private val handleTimes = ArrayList<Long>()
    private val showTimes = ArrayList<Long>()
    private val commitTimes = ArrayList<Long>()
    private val suggestTimes = ArrayList<Long>()
    private val engineTimes = ArrayList<Long>()
    private val swipeTimes = ArrayList<Long>()
    private val frameTimes = ArrayList<Long>()
    private val frameGaps = ArrayList<Long>()
    private var tapsOnNextFrame = 0
    private var lateFrames = 0
    private var tapsReadAsSwipe = 0
    private var lastVsyncNs = 0L
    private var lastLiftNs = 0L
    private var refreshRate = 0f

    private var windowRef = WeakReference<Window>(null)
    private var observedWindow: Window? = null
    private val frameHandler by lazy { Handler(HandlerThread("TypingLab").apply { start() }.looper) }

    @Volatile
    private var recording = false

    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _result = MutableStateFlow<Result?>(null)
    val result = _result.asStateFlow()

    // ---- Control, main thread only ----

    /** Whether the Avatartype keyboard is running, so there is something to measure. */
    fun isKeyboardRunning(): Boolean = windowRef.get() != null

    /** Called by the keyboard service whenever it has a new window. */
    fun setKeyboardWindow(window: Window?) {
        stopObserving()
        windowRef = WeakReference(window)
        if (recording) startObserving()
    }

    fun start() {
        synchronized(lock) {
            pendingTaps.clear()
            listOf(handleTimes, showTimes, commitTimes, suggestTimes, engineTimes, swipeTimes, frameTimes, frameGaps)
                .forEach { it.clear() }
            tapsOnNextFrame = 0
            lateFrames = 0
            tapsReadAsSwipe = 0
            lastVsyncNs = 0L
            lastLiftNs = 0L
        }
        _result.value = null
        startObserving()
        recording = true
        _isRecording.value = true
    }

    fun stop(context: Context) {
        if (!recording) return
        recording = false
        _isRecording.value = false
        stopObserving()
        val result = synchronized(lock) { summarize() }
        _result.value = result
        if (showTimes.isNotEmpty() || commitTimes.isNotEmpty() || swipeTimes.isNotEmpty()) {
            keep(context, result)
        }
    }

    private fun startObserving() {
        val window = windowRef.get() ?: return
        refreshRate = window.decorView.display?.refreshRate ?: 0f
        runCatching { window.addOnFrameMetricsAvailableListener(frameListener, frameHandler) }
            .onSuccess { observedWindow = window }
    }

    private fun stopObserving() {
        observedWindow?.let { window ->
            runCatching { window.removeOnFrameMetricsAvailableListener(frameListener) }
        }
        observedWindow = null
    }

    // ---- Hooks ----

    /** The key under a finger that went down has been marked as pressed. */
    fun onKeyDownHandled(event: MotionEvent) {
        if (!recording) return
        val touchNs = event.timeNs()
        val now = System.nanoTime()
        synchronized(lock) {
            handleTimes.addSample(now - touchNs)
            pendingTaps.addLast(PendingTap(touchNs, now))
        }
    }

    /** A finger was lifted from a key, nothing has been done about it yet. */
    fun onKeyLifted(event: MotionEvent) {
        if (!recording) return
        synchronized(lock) { lastLiftNs = event.timeNs() }
    }

    /** A finger was lifted and the text (or key action) has been sent to the app. */
    fun onKeyUpHandled(event: MotionEvent) {
        if (!recording) return
        val touchNs = event.timeNs()
        val now = System.nanoTime()
        synchronized(lock) {
            commitTimes.addSample(now - touchNs)
        }
    }

    /** A tap on a letter typed nothing, because the finger moved enough to count as a swipe. */
    fun onTapReadAsSwipe() {
        if (!recording) return
        synchronized(lock) { tapsReadAsSwipe++ }
    }

    /** When the key was lifted that suggestions are now requested for, or 0. Each lift is handed out once. */
    fun takeKeyLift(): Long {
        if (!recording) return 0L
        return synchronized(lock) { lastLiftNs.also { lastLiftNs = 0L } }
    }

    /** Suggestions for the word being typed are ready to be shown. */
    fun onSuggestionsReady(keyLiftNs: Long) {
        if (!recording || keyLiftNs == 0L) return
        val now = System.nanoTime()
        synchronized(lock) { suggestTimes.addSample(now - keyLiftNs) }
    }

    /** Runs [block], the suggestion engine's own work, and notes how long it took. */
    inline fun <T> timeEngine(block: () -> T): T {
        val startNs = System.nanoTime()
        return block().also { onEngineDone(System.nanoTime() - startNs) }
    }

    fun onEngineDone(durationNs: Long) {
        if (!recording) return
        synchronized(lock) { engineTimes.addSample(durationNs) }
    }

    /** A swipe became a word [durationNs] after the finger was lifted. */
    fun onSwipeDone(durationNs: Long) {
        if (!recording) return
        synchronized(lock) { swipeTimes.addSample(durationNs) }
    }

    private val frameListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ -> onFrame(metrics) }

    private fun onFrame(metrics: FrameMetrics) {
        if (!recording || metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
        val vsyncNs = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        // Compose works out what changed in the frame's animation step. A key pressed later than that can only
        // be part of the next frame.
        val composeStartNs = vsyncNs + metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) +
            metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION)
        val intervalNs = if (refreshRate > 0f) (1e9 / refreshRate).toLong() else 16_666_667L
        val deadlineNs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            metrics.getMetric(FrameMetrics.DEADLINE).takeIf { it > 0L } ?: intervalNs
        } else {
            intervalNs
        }
        synchronized(lock) {
            frameTimes.addSample(totalNs)
            val isLate = totalNs > deadlineNs
            if (isLate) lateFrames++
            if (lastVsyncNs != 0L) frameGaps.addSample(vsyncNs - lastVsyncNs)
            lastVsyncNs = vsyncNs
            while (pendingTaps.isNotEmpty() && pendingTaps.first().handledNs <= composeStartNs) {
                val tap = pendingTaps.removeFirst()
                if (composeStartNs - tap.handledNs > PendingTapTimeoutNs) continue
                showTimes.addSample(vsyncNs + totalNs - tap.touchNs)
                if (!isLate && vsyncNs - tap.touchNs <= intervalNs) tapsOnNextFrame++
            }
        }
    }

    // ---- Results ----

    private fun summarize(): Result {
        val title = "Build ${BuildConfig.BUILD_COMMIT_HASH.take(7)}, " +
            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val rows = buildList {
            add(Row("Key presses", handleTimes.size.toString()))
            add(Row("Touch to key shown", showTimes.describe()))
            add(Row("Shown on the next frame", share(tapsOnNextFrame, showTimes.size)))
            add(Row("Waiting before the key reacts", handleTimes.describe()))
            add(Row("Finger lifted to letter sent", commitTimes.describe()))
            add(Row("Finger lifted to suggestions", suggestTimes.describe()))
            add(Row("Suggestion engine alone", engineTimes.describe()))
            if (swipeTimes.isNotEmpty()) add(Row("Swipe finished to word typed", swipeTimes.describe()))
            add(Row("Late frames", share(lateFrames, frameTimes.size)))
            add(Row("Time per frame", frameTimes.describe()))
            add(Row("Taps lost, read as a swipe", tapsReadAsSwipe.toString()))
            add(Row("Screen", screenSpeed()))
            add(Row("Phone", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"))
        }
        return Result(title, rows)
    }

    /** The speed the screen reports, and the speed at which keyboard frames really followed each other. */
    private fun screenSpeed(): String {
        val reported = "${refreshRate.roundToInt()} Hz"
        // Pauses between key presses aren't animation, so only close frames count.
        val close = frameGaps.filter { it in 4 * NsPerMs..40 * NsPerMs }.sorted()
        if (close.size < 10) return reported
        val measured = (1e9 / close[close.size / 5]).roundToInt()
        return "$reported, keyboard drew at up to about $measured Hz"
    }

    private fun share(part: Int, whole: Int): String =
        if (whole == 0) "no data" else "${(100.0 * part / whole).roundToInt()}% ($part of $whole)"

    private fun List<Long>.describe(): String {
        if (isEmpty()) return "no data"
        val sorted = sorted()
        fun ms(percent: Int) = String.format(
            Locale.ENGLISH, "%.1f", sorted[(sorted.size * percent / 100).coerceAtMost(sorted.lastIndex)] / 1e6
        )
        return "${ms(50)} ms typical, ${ms(95)} ms slow, ${ms(100)} ms worst"
    }

    private fun ArrayList<Long>.addSample(value: Long) {
        if (size < MaxSamples) add(value.coerceAtLeast(0L))
    }

    private fun MotionEvent.timeNs(): Long = eventTime * NsPerMs

    // ---- Earlier results, kept on the phone so builds can be compared ----

    private fun file(context: Context) = File(context.noBackupFilesDir, "typing-lab.txt")

    /** Earlier results as text, newest first. */
    fun earlierResults(context: Context): List<String> = runCatching {
        file(context).takeIf { it.isFile }?.readText()?.split(Separator)?.filter { it.isNotBlank() }
    }.getOrNull().orEmpty()

    private fun keep(context: Context, result: Result) {
        runCatching {
            val all = listOf(result.asText()) + earlierResults(context)
            file(context).writeText(all.take(MaxKeptResults).joinToString(Separator))
        }
    }

    fun forgetResults(context: Context) {
        file(context).delete()
        _result.value = null
    }
}

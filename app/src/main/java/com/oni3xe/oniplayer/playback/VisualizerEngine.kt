package com.oni3xe.oniplayer.playback

import android.media.audiofx.Visualizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The player's audio session id, published by [PlaybackService] (same process). 0 = none yet. */
object AudioSession {
    val id = MutableStateFlow(0)
}

/**
 * Real audio-reactive spectrum: android.media.audiofx.Visualizer on the player's own audio session
 * (needs RECORD_AUDIO; it reads only OniPlayer's output, nothing is recorded or stored). The UI
 * starts it while Now Playing is on screen and stops it when it leaves. Any failure (no permission,
 * effect busy, unsupported device) reports [Mode.Unavailable] so the UI falls back to the styled
 * animation; it never throws into the UI.
 */
object VisualizerEngine {
    enum class Mode { Off, Live, Unavailable }

    private var viz: Visualizer? = null
    private var session = 0
    private var last: FloatArray? = null

    private val _levels = MutableStateFlow<FloatArray?>(null)
    val levels: StateFlow<FloatArray?> = _levels
    private val _mode = MutableStateFlow(Mode.Off)
    val mode: StateFlow<Mode> = _mode

    /**
     * The Visualizer delivers its callbacks on the looper of the thread that created it, which was the main thread.
     * It is created on this thread instead, so the ~20 Hz capture (FFT read, band maths, smoothing) never lands
     * on the thread that also runs the UI and the player's callbacks.
     */
    private val thread by lazy { android.os.HandlerThread("OniVisualizer").apply { start() } }
    private val handler by lazy { android.os.Handler(thread.looper) }

    /** Starts capture on the player's audio session. Safe to call from any thread; the work runs on the capture thread. */
    fun start(sessionId: Int) {
        handler.post { startNow(sessionId) }
    }

    /** Stops capture. Safe to call from any thread. */
    fun stop() {
        handler.post { stopNow() }
    }

    @Synchronized
    private fun startNow(sessionId: Int) {
        // Session 0 (global output mix) is only the last resort, when the player's session isn't known yet.
        if (viz != null && session == sessionId) return
        stopNow()
        val v = runCatching { Visualizer(sessionId) }.getOrNull()
        if (v == null) { _mode.value = Mode.Unavailable; return }
        val ok = runCatching {
            v.enabled = false
            val range = Visualizer.getCaptureSizeRange()
            v.captureSize = 1024.coerceIn(range[0], range[1])
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit
                    override fun onFftDataCapture(visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft == null) return
                        val next = Spectrum.smooth(last, Spectrum.bands(fft, samplingRate / 1000))
                        last = next
                        _levels.value = next
                    }
                },
                Visualizer.getMaxCaptureRate(), false, true,
            )
            v.enabled = true
        }.isSuccess
        if (!ok) {
            runCatching { v.release() }
            _mode.value = Mode.Unavailable
            return
        }
        viz = v
        session = sessionId
        _mode.value = Mode.Live
    }

    @Synchronized
    private fun stopNow() {
        viz?.let { runCatching { it.enabled = false }; runCatching { it.release() } }
        viz = null
        session = 0
        last = null
        _levels.value = null
        if (_mode.value == Mode.Live) _mode.value = Mode.Off
    }
}

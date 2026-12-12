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

    @Synchronized
    fun start(sessionId: Int) {
        // Session 0 (global output mix) is only the last resort, when the player's session isn't known yet.
        if (viz != null && session == sessionId) return
        stop()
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
    fun stop() {
        viz?.let { runCatching { it.enabled = false }; runCatching { it.release() } }
        viz = null
        session = 0
        last = null
        _levels.value = null
        if (_mode.value == Mode.Live) _mode.value = Mode.Off
    }
}

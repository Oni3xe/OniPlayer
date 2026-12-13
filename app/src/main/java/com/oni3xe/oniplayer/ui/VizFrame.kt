package com.oni3xe.oniplayer.ui

import androidx.compose.runtime.Stable
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.playback.VisualFeed
import kotlin.math.floor

/**
 * The frame every Now Playing visualizer draws, produced inside the draw phase. [liveNow] and [clockNow] read
 * snapshot state, so a new feed frame or clock tick invalidates drawing only; nothing here is read during
 * composition. Peaks and the waveform smoothing advance once per distinct input frame, however many
 * times it is drawn.
 */
@Stable
class VizFrame(private val liveNow: () -> FloatArray?, private val clockNow: () -> Long) {
    private var keyMode: SpectrumMode? = null
    private var keyLive: FloatArray? = null
    private var keyClock = Long.MIN_VALUE
    private var cur: FloatArray = Spectrum.simulated(0)
    private var peaksArr: FloatArray? = null
    private var waveArr: FloatArray? = null
    private var last: FloatArray? = null

    /** The band levels for [mode] (Spectrum.BANDS values in 0..1). Call first in a draw: it advances the frame. */
    fun levels(mode: SpectrumMode): FloatArray {
        val live = if (mode == SpectrumMode.Live) liveNow() else null
        val clock = if (mode == SpectrumMode.Simulated || (mode == SpectrumMode.Live && live == null)) clockNow() else 0L
        if (mode == keyMode && live === keyLive && clock == keyClock) return cur
        keyMode = mode; keyLive = live; keyClock = clock
        cur = when (mode) {
            SpectrumMode.Live -> live ?: Spectrum.simulated(clock)
            SpectrumMode.Simulated -> Spectrum.simulated(clock)
            SpectrumMode.Still -> Spectrum.simulated(0)
            SpectrumMode.Frozen -> Spectrum.frozen(last)
        }
        if (mode != SpectrumMode.Frozen) {
            last = cur
            peaksArr = Spectrum.peaks(peaksArr, cur)
            waveArr = VisualFeed.smooth(waveArr, cur)
        }
        return cur
    }

    /** Peak caps for the last frame (a dimmed copy while frozen). */
    fun peaks(mode: SpectrumMode): FloatArray? = if (mode == SpectrumMode.Frozen) Spectrum.frozen(peaksArr) else peaksArr

    /** The attack-fast, decay-slow copy of the last frame, for the waveform modes. */
    fun smoothed(): FloatArray = waveArr ?: cur
}


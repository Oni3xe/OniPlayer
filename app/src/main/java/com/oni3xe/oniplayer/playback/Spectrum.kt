package com.oni3xe.oniplayer.playback

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** Pure spectrum math for the Now Playing visualizer (android.media.audiofx.Visualizer FFT bytes in, 0..1 bands out). */
object Spectrum {
    const val BANDS = 24
    const val MIN_HZ = 40.0
    const val MAX_HZ = 16_000.0
    /** Magnitudes map to 0..1 between these (dB of the 8-bit FFT magnitude). */
    const val FLOOR_DB = 6.0
    const val CEIL_DB = 40.0

    /** [bands] + 1 log-spaced edges from [minHz] to [maxHz]. */
    fun edges(bands: Int = BANDS, minHz: Double = MIN_HZ, maxHz: Double = MAX_HZ): DoubleArray {
        val a = ln(minHz)
        val b = ln(maxHz)
        return DoubleArray(bands + 1) { i -> exp(a + (b - a) * i / bands) }
    }

    /**
     * Visualizer FFT layout: [0] = DC real, [1] = Nyquist real, then (re, im) pairs for bins 1 until n/2.
     * Returns the magnitude of bins 0..n/2.
     */
    fun magnitudes(fft: ByteArray): FloatArray {
        val n = fft.size
        if (n < 2) return FloatArray(0)
        val half = n / 2
        val out = FloatArray(half + 1)
        out[0] = kotlin.math.abs(fft[0].toFloat())
        out[half] = kotlin.math.abs(fft[1].toFloat())
        for (k in 1 until half) out[k] = hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat())
        return out
    }

    /**
     * FFT bytes to [bands] levels in 0..1. [samplingRateHz] is the capture's sampling rate (Visualizer
     * reports milliHertz; divide by 1000). Each band takes the loudest bin inside it, or the nearest
     * bin when it is narrower than one bin.
     */
    fun bands(fft: ByteArray, samplingRateHz: Int, bands: Int = BANDS): FloatArray {
        val mags = magnitudes(fft)
        if (mags.isEmpty() || samplingRateHz <= 0) return FloatArray(bands)
        val n = fft.size
        val binHz = samplingRateHz.toDouble() / n
        val nyquist = samplingRateHz / 2.0
        val e = edges(bands, MIN_HZ, minOf(MAX_HZ, nyquist))
        return FloatArray(bands) { i ->
            var lo = (e[i] / binHz).toInt().coerceIn(1, mags.lastIndex)
            var hi = (e[i + 1] / binHz).toInt().coerceIn(1, mags.lastIndex)
            if (hi < lo) hi = lo
            var m = 0f
            for (k in lo..hi) m = max(m, mags[k])
            level(m)
        }
    }

    fun level(magnitude: Float): Float {
        val db = 20 * log10(magnitude.toDouble() + 1.0)
        return ((db - FLOOR_DB) / (CEIL_DB - FLOOR_DB)).coerceIn(0.0, 1.0).toFloat()
    }

    /** Fast attack, slow release: rising bands jump [attack] of the way, falling ones [decay]. */
    fun smooth(prev: FloatArray?, next: FloatArray, attack: Float = 0.7f, decay: Float = 0.18f): FloatArray {
        if (prev == null || prev.size != next.size) return next.copyOf()
        return FloatArray(next.size) { i ->
            val p = prev[i]
            val n = next[i]
            (p + (n - p) * (if (n > p) attack else decay)).coerceIn(0f, 1f)
        }
    }

    /** Peak caps: jump up to the level, otherwise fall by [fall] per frame. */
    fun peaks(prev: FloatArray?, levels: FloatArray, fall: Float = 0.02f): FloatArray {
        if (prev == null || prev.size != levels.size) return levels.copyOf()
        return FloatArray(levels.size) { i -> max(levels[i], prev[i] - fall).coerceIn(0f, 1f) }
    }

    /**
     * The styled fallback (mic permission denied, Visualizer unavailable): a deterministic, music-like
     * shape that drifts with [timeMs]. Pure, so screenshots and tests can pin a frame.
     */
    fun simulated(timeMs: Long, bands: Int = BANDS): FloatArray {
        val t = timeMs / 1000.0
        val beat = 0.5 + 0.5 * sin(t * 2 * PI * 2.0)
        return FloatArray(bands) { i ->
            val u = i.toDouble() / (bands - 1)
            val body = 0.55 * sin(PI * u * 0.9 + 0.2) + 0.25
            val wobble = 0.18 * sin(t * (1.3 + i * 0.37) + i * 1.7) + 0.1 * sin(t * (2.9 + i * 0.11) + i)
            val kick = if (i < 5) 0.25 * beat * (1 - i / 5.0) else 0.0
            (body + wobble + kick).coerceIn(0.04, 1.0).toFloat()
        }
    }

    /** Frozen bars for the paused state: a scaled copy of the last frame. */
    fun frozen(levels: FloatArray?, bands: Int = BANDS): FloatArray =
        (levels ?: simulated(0, bands)).let { l -> FloatArray(bands) { i -> (l.getOrElse(i) { 0f } * 0.32f + 0.04f).coerceIn(0f, 1f) } }
}

package com.oni3xe.oniplayer.playback

import kotlin.math.max

/**
 * One shared feed for every Now Playing visualizer (spectrum, glow, waveform outline and bars).
 * [levels] are the 0..1 band levels the spectrum already uses, live from the Visualizer FFT when it runs,
 * otherwise the simulated feed. Pure mapping and smoothing, so tests can pin it.
 */
object VisualFeed {
    enum class Source { Live, Simulated, Still, Frozen }

    fun source(live: Boolean, paused: Boolean, reduceMotion: Boolean): Source = when {
        paused -> Source.Frozen
        live -> Source.Live
        reduceMotion -> Source.Still
        else -> Source.Simulated
    }

    /** Picks the frame: live levels when the source is live and present, else the simulated feed. */
    fun frame(source: Source, liveLevels: FloatArray?, clockMs: Long, last: FloatArray?): FloatArray = when (source) {
        Source.Live -> liveLevels ?: Spectrum.simulated(clockMs)
        Source.Simulated -> Spectrum.simulated(clockMs)
        Source.Still -> Spectrum.simulated(0)
        Source.Frozen -> Spectrum.frozen(last)
    }

    /** Attack fast, release slow, so the waveform modes don't jitter. Applied on top of the feed. */
    fun smooth(prev: FloatArray?, next: FloatArray, attack: Float = 0.8f, decay: Float = 0.45f): FloatArray =
        Spectrum.smooth(prev, next, attack, decay)

    /** Resamples [levels] to [count] columns by linear interpolation (band 0 = bass on the left). */
    fun resample(levels: FloatArray, count: Int): FloatArray {
        if (count <= 0) return FloatArray(0)
        if (levels.isEmpty()) return FloatArray(count)
        if (levels.size == 1) return FloatArray(count) { levels[0].coerceIn(0f, 1f) }
        return FloatArray(count) { i ->
            val u = if (count == 1) 0f else i.toFloat() / (count - 1) * (levels.size - 1)
            val lo = u.toInt().coerceIn(0, levels.size - 1)
            val hi = (lo + 1).coerceAtMost(levels.size - 1)
            val f = u - lo
            (levels[lo] * (1 - f) + levels[hi] * f).coerceIn(0f, 1f)
        }
    }

    /**
     * Groups [levels] into [count] bands (band 0 = bass), each the loudest of the levels it covers, so a narrow peak
     * is not lost the way linear resampling would drop it.
     */
    fun group(levels: FloatArray, count: Int): FloatArray {
        if (count <= 0) return FloatArray(0)
        if (levels.isEmpty()) return FloatArray(count)
        return FloatArray(count) { i ->
            val lo = (i.toLong() * levels.size / count).toInt().coerceIn(0, levels.size - 1)
            val hi = (((i + 1).toLong() * levels.size / count).toInt() - 1).coerceIn(lo, levels.size - 1)
            var m = 0f
            for (k in lo..hi) if (levels[k] > m) m = levels[k]
            m.coerceIn(0f, 1f)
        }
    }

    /** Vertical bars: one height per column, from the FFT band levels. */
    fun bars(levels: FloatArray, count: Int = 20): FloatArray = resample(levels, count)

    /**
     * Outline: the same FFT magnitudes as a mirrored contour, with no neighbour smoothing, so it stays jagged. FFT is used rather than the waveform capture: the engine only captures FFT,
     * and band magnitudes give a stable contour without the raw sample noise of the waveform bytes.
     */
    fun outline(levels: FloatArray, count: Int = 48): FloatArray = resample(levels, count)

    data class Energy(val bass: Float, val overall: Float)

    /** Bass = mean of the lowest quarter of the bands; overall = mean of all bands. */
    fun energy(levels: FloatArray): Energy {
        if (levels.isEmpty()) return Energy(0f, 0f)
        val q = max(1, levels.size / 4)
        var b = 0f
        for (i in 0 until q) b += levels[i]
        var s = 0f
        for (v in levels) s += v
        return Energy((b / q).coerceIn(0f, 1f), (s / levels.size).coerceIn(0f, 1f))
    }

    /** Overall volume: RMS of the band levels, 0..1. */
    fun volume(levels: FloatArray): Float {
        if (levels.isEmpty()) return 0f
        var s = 0f
        for (v in levels) s += v * v
        return kotlin.math.sqrt(s / levels.size).coerceIn(0f, 1f)
    }

    data class Glow(val reach: Float, val brightness: Float)

    /** Glow reach (fraction of the fan width right of the art) and brightness, both rising with volume. */
    fun glow(volume: Float): Glow {
        val v = volume.coerceIn(0f, 1f)
        return Glow(reach = 0.12f + 0.88f * v, brightness = 0.25f + 0.75f * v)
    }

    /** Attack/release easing for the glow: rises quickly, falls slowly, so it breathes instead of jittering. */
    fun ease(prev: Float, target: Float, attack: Float = 0.7f, release: Float = 0.3f): Float =
        (prev + (target - prev) * (if (target > prev) attack else release)).coerceIn(0f, 1f)

    /** Smooth a parameter toward the target (frame-rate independent enough at ~60fps). */
    fun approach(prev: Float, target: Float, k: Float = 0.12f): Float = prev + (target - prev) * k
}

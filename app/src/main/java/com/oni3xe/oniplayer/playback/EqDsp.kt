package com.oni3xe.oniplayer.playback

import com.oni3xe.oniplayer.data.EqCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Computed gain staging for the 32-bit float audio path.
 *
 * [eqPreampDb] is always <= 0 dB: minus the largest positive EQ band boost so boosted bands never push
 * full-scale audio into digital clipping. [replayGainDb] is peak-protected so ReplayGain cannot clip either.
 * When [bypassed] is true, the processor performs zero DSP (bit-transparent passthrough).
 */
data class HeadroomPlan(
    val eqActive: Boolean,
    val eqPreampDb: Float,
    val replayGainDb: Float,
    val totalPreampDb: Float,
    val preampLinear: Float,
    val bypassed: Boolean,
)

object EqHeadroom {
    const val FLAT_EPSILON_DB = 0.01f

    fun dbToLinear(db: Float): Float = 10.0.pow(db.toDouble() / 20.0).toFloat()

    /**
     * Computes automatic headroom compensation and ReplayGain attenuation.
     *
     * - EQ headroom: pre-gain = -(max positive band boost). Cuts alone need 0 dB headroom.
     * - ReplayGain: when enabled, capped by peak headroom (-20 * log10(peak)) when peak > 0,
     *   or capped at 0 dB (attenuation only) when peak is unknown so unknown peaks never clip.
     */
    fun compute(
        curveDb: List<Float>,
        eqEnabled: Boolean,
        replayGainDb: Float = 0f,
        replayGainPeak: Float? = null,
        replayGainEnabled: Boolean = false,
    ): HeadroomPlan {
        val eqActive = eqEnabled && curveDb.any { it.isFinite() && abs(it) >= FLAT_EPSILON_DB }
        val maxBoostDb = if (eqActive) {
            curveDb.asSequence().filter { it.isFinite() }.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        } else {
            0f
        }
        val eqPreampDb = if (maxBoostDb > 0f) -maxBoostDb else 0f

        val effectiveRgDb = if (replayGainEnabled && replayGainDb.isFinite()) {
            if (replayGainPeak != null && replayGainPeak.isFinite() && replayGainPeak > 0f) {
                val maxSafeDb = (-20.0 * log10(replayGainPeak.toDouble())).toFloat()
                minOf(replayGainDb, maxSafeDb)
            } else {
                minOf(replayGainDb, 0f)
            }
        } else {
            0f
        }

        val totalPreampDb = eqPreampDb + effectiveRgDb
        val bypassed = !eqActive && abs(effectiveRgDb) < FLAT_EPSILON_DB
        val preampLinear = if (bypassed) 1f else dbToLinear(totalPreampDb)
        return HeadroomPlan(
            eqActive = eqActive,
            eqPreampDb = eqPreampDb,
            replayGainDb = effectiveRgDb,
            totalPreampDb = totalPreampDb,
            preampLinear = preampLinear,
            bypassed = bypassed,
        )
    }
}

/**
 * Transparent last-resort soft limiter.
 *
 * Below [THRESHOLD] (-0.3 dBFS) it is exact 1:1 identity (zero coloration).
 * Above [THRESHOLD] a C1-continuous rational soft knee smoothly approaches [CEILING] (-0.04 dBFS)
 * so overlapping adjacent biquad boosts can never hard-clip past 0 dBFS.
 */
object SoftLimiter {
    /** -0.3 dBFS */
    const val THRESHOLD = 0.96605088f
    /** -0.0435 dBFS */
    const val CEILING = 0.995f
    private const val HEADROOM = CEILING - THRESHOLD

    fun process(sample: Float): Float {
        if (!sample.isFinite()) return 0f
        val a = abs(sample)
        if (a <= THRESHOLD) return sample
        val excess = a - THRESHOLD
        val shaped = THRESHOLD + HEADROOM * (excess / (excess + HEADROOM))
        return if (sample >= 0f) shaped else -shaped
    }
}

/**
 * RBJ Audio EQ Cookbook peaking biquad filter with Double-precision state (Direct Form II Transposed).
 * Double state prevents low-frequency (31 Hz / 62 Hz) coefficient quantization noise at 48-192 kHz.
 */
class BiquadPeakingFilter(channels: Int) {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    @Volatile
    var active: Boolean = false
        private set

    fun configure(sampleRate: Double, centerHz: Double, gainDb: Double, q: Double = OCTAVE_Q) {
        if (!gainDb.isFinite() || abs(gainDb) < EqHeadroom.FLAT_EPSILON_DB || centerHz <= 0.0 || centerHz >= sampleRate * 0.45) {
            b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
            active = false
            return
        }
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
        active = true
    }

    fun process(x: Double, ch: Int): Double {
        val y = b0 * x + z1[ch]
        z1[ch] = b1 * x - a1 * y + z2[ch]
        z2[ch] = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    companion object {
        /** 1-octave Q for ISO 10-band octave center frequencies (31..16000 Hz). */
        const val OCTAVE_Q = 1.4142135623730951
    }
}

/**
 * 10-band float32 EQ + automatic headroom preamp + transparent last-resort limiter.
 * Processes interleaved float samples at the source sample rate with zero resampling.
 */
class FloatEqDsp(val channels: Int, val sampleRate: Int) {
    private val filters = Array(EqCurve.BANDS) { BiquadPeakingFilter(channels) }
    private var plan = EqHeadroom.compute(EqCurve.flat(), eqEnabled = false)

    fun update(curveDb: List<Float>, nextPlan: HeadroomPlan) {
        plan = nextPlan
        val sr = sampleRate.toDouble()
        for (b in 0 until EqCurve.BANDS) {
            val g = if (nextPlan.eqActive) curveDb.getOrElse(b) { 0f }.toDouble() else 0.0
            filters[b].configure(sr, EqCurve.FREQS[b].toDouble(), g)
        }
    }

    fun reset() {
        for (f in filters) f.reset()
    }

    fun processInterleaved(samples: FloatArray, sampleCount: Int) {
        val p = plan
        if (p.bypassed || channels <= 0) return
        val gain = p.preampLinear.toDouble()
        val eqOn = p.eqActive
        var i = 0
        while (i < sampleCount) {
            val ch = i % channels
            var s = samples[i].toDouble() * gain
            if (eqOn) {
                for (b in 0 until EqCurve.BANDS) {
                    val f = filters[b]
                    if (f.active) s = f.process(s, ch)
                }
            }
            samples[i] = SoftLimiter.process(s.toFloat())
            i++
        }
    }
}

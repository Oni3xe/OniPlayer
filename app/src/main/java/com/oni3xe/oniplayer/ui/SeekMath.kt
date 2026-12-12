package com.oni3xe.oniplayer.ui

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Pure math for the waveform seek bar. */
object SeekMath {
    /** Touch x (px) to a 0..1 fraction of the bar, between the bar's start and end padding. */
    fun fraction(x: Float, width: Float, padStart: Float = 0f, padEnd: Float = 0f): Float {
        val w = width - padStart - padEnd
        if (w <= 0f) return 0f
        return ((x - padStart) / w).coerceIn(0f, 1f)
    }

    fun positionMs(fraction: Float, durationMs: Long): Long = if (durationMs <= 0) 0 else (fraction.coerceIn(0f, 1f) * durationMs).toLong()

    fun fractionOf(positionMs: Long, durationMs: Long): Float = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    fun remainingMs(positionMs: Long, durationMs: Long): Long = (durationMs - positionMs).coerceAtLeast(0)

    fun percent(positionMs: Long, durationMs: Long): Int = (fractionOf(positionMs, durationMs) * 100).toInt()

    /** Columns whose start lies before the playhead are "played". */
    fun playedColumns(fraction: Float, columns: Int): Int = (fraction.coerceIn(0f, 1f) * columns).toInt().coerceIn(0, columns)

    /** Accessibility / keyboard step: 5 seconds, clamped. */
    fun step(positionMs: Long, durationMs: Long, forward: Boolean, stepMs: Long = 5_000): Long =
        (positionMs + if (forward) stepMs else -stepMs).coerceIn(0, durationMs.coerceAtLeast(0))
}

/**
 * The seek bar's waveform columns, 0..1 tall. This is a styled shape seeded from the track (decoding
 * the whole file for a real waveform is a later step); the same track always draws the same shape.
 */
object Waveform {
    fun columns(seed: String, count: Int): FloatArray {
        var h = seed.hashCode().toLong() and 4294967295L
        fun rnd(): Double {
            h = (h * 1103515245L + 12345L) and 2147483647L
            return h / 2147483647.0
        }
        val f1 = 7.0 + rnd() * 5
        val f2 = 19.0 + rnd() * 9
        return FloatArray(count) { c ->
            val u = c.toDouble() / count
            var v = (abs(sin(u * f1) * 0.6 + sin(u * f2 + 1) * 0.3 + 0.15 * rnd())).pow(0.9)
            if (u < 0.06 || u > 0.95) v *= 0.45
            (0.18 + 0.82 * v.coerceIn(0.0, 1.0)).toFloat()
        }
    }
}

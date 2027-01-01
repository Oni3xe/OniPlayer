package com.oni3xe.oniplayer.data

import kotlin.math.log10
import kotlin.math.pow

/** The 10-band curve EQ: frequencies, limits, built-in presets and the curve maths (pure, unit tested). */
object EqCurve {
    val FREQS = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    const val BANDS = 10
    /** Curve range in dB. */
    const val MIN_DB = -12f
    const val MAX_DB = 12f
    const val NAME_MAX = 24

    fun flat() = List(BANDS) { 0f }

    fun clamp(v: Float) = v.coerceIn(MIN_DB, MAX_DB)

    /** Built-in presets, in menu order. Gains in dB per [FREQS] band. */
    val PRESETS: List<Pair<String, List<Float>>> = listOf(
        "Flat" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Bass Boost" to listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Treble Boost" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f),
        "Vocal" to listOf(-2f, -2f, -1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f),
        "Rock" to listOf(4f, 3f, 2f, 0f, -1f, -1f, 0f, 2f, 3f, 4f),
        "Electronic" to listOf(5f, 4f, 1f, 0f, -2f, 2f, 1f, 1f, 4f, 5f),
        "Hip-Hop" to listOf(5f, 4f, 3f, 1f, -1f, -1f, 1f, 0f, 2f, 3f),
        "Acoustic" to listOf(3f, 2f, 1f, 1f, 2f, 2f, 3f, 3f, 2f, 1f),
        "Late Night" to listOf(-3f, -2f, 0f, 1f, 2f, 2f, 1f, 0f, -1f, -2f),
    )

    fun preset(name: String): List<Float>? = PRESETS.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    fun same(a: List<Float>, b: List<Float>, eps: Float = 0.05f) = a.size == b.size && a.indices.all { kotlin.math.abs(a[it] - b[it]) <= eps }

    /**
     * Monotone cubic (Fritsch-Carlson) through [xs] (increasing) and [ys]: smooth, and never overshoots the
     * neighbouring points. Returns the value at [x], clamped to the end values outside the range.
     */
    fun interpolate(xs: FloatArray, ys: FloatArray, x: Float): Float {
        val n = xs.size
        if (n == 0) return 0f
        if (n == 1 || x <= xs[0]) return ys[0]
        if (x >= xs[n - 1]) return ys[n - 1]
        val d = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2
        for (i in 0 until n - 1) {
            if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / kotlin.math.sqrt(s)
                m[i] = t * a * d[i]
                m[i + 1] = t * b * d[i]
            }
        }
        var k = 0
        while (k < n - 2 && x > xs[k + 1]) k++
        val h = xs[k + 1] - xs[k]
        val t = (x - xs[k]) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * ys[k] + (t3 - 2 * t2 + t) * h * m[k] + (-2 * t3 + 3 * t2) * ys[k + 1] + (t3 - t2) * h * m[k + 1]
    }

    /** The curve value at [hz], on a log-frequency axis. */
    fun valueAt(curve: List<Float>, hz: Float): Float =
        interpolate(FloatArray(BANDS) { log10(FREQS[it].toFloat()) }, FloatArray(BANDS) { curve.getOrElse(it) { 0f } }, log10(hz.coerceAtLeast(1f)))

    /** Maps the 10-band curve onto the device's legacy Equalizer bands ([centersHz]) by log-frequency interpolation. */
    fun mapToLegacy(curve: List<Float>, centersHz: List<Int>): List<Float> = centersHz.map { valueAt(curve, it.toFloat()) }

    /** Name check for custom EQs and playlists: trimmed, non-empty, at most [NAME_MAX] chars, unique (case-insensitive) among [taken]. */
    fun nameError(name: String, taken: Collection<String>, self: String? = null): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "!! NAME REQUIRED"
            n.length > NAME_MAX -> "!! MAX " + NAME_MAX + " CHARACTERS"
            taken.any { it.trim().equals(n, ignoreCase = true) && (self == null || !it.trim().equals(self.trim(), ignoreCase = true)) } -> "!! NAME ALREADY USED"
            else -> null
        }
    }

    fun dbToMb(db: Float) = (db * 100).toInt()
    fun mbToDb(mb: Int) = mb / 100f

    @Suppress("unused")
    private fun unused() = 10f.pow(0)
}

/** One saved custom EQ. */
data class CustomEq(val name: String, val gains: List<Float>)

/** What the EQ screen shows about where the sound is shaped. */
enum class EqBackend { FloatDsp, Dynamics, Legacy, Unavailable }

/** Picks the backend: DynamicsProcessing (API 28+) first, then the legacy Equalizer, else unavailable. */
object EqBackendChoice {
    fun choose(sdkInt: Int, dynamicsOk: Boolean, legacyOk: Boolean): EqBackend = when {
        sdkInt >= 28 && dynamicsOk -> EqBackend.Dynamics
        legacyOk -> EqBackend.Legacy
        else -> EqBackend.Unavailable
    }
}

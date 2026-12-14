package com.oni3xe.oniplayer.ui

import android.content.SharedPreferences

/** Now Playing visualizer styles, picked from the HUD picker on the fan. */
enum class VizStyle(val key: String, val label: String) {
    Spectrum("spectrum", "SPECTRUM BANDS"),
    Glow("glow", "GLOW"),
    WaveOutline("wave_outline", "WAVEFORM · OUTLINE"),
    WaveBars("wave_bars", "WAVEFORM · BARS"),
    HBars("hbars", "HORIZONTAL BARS"),
    None("none", "NONE");

    /** Spectrum, Glow and the horizontal bars follow the sound, so they can use the Visualizer (RECORD_AUDIO). */
    val reactive: Boolean get() = this == Spectrum || this == Glow || this == HBars

    companion object {
        fun fromKey(key: String?): VizStyle = entries.firstOrNull { it.key == key } ?: Spectrum
    }
}

/** Remembers the picked visualizer style and whether RECORD_AUDIO was denied. */
class VizStore(private val prefs: SharedPreferences) {
    fun load(): VizStyle = VizStyle.fromKey(prefs.getString(KEY_STYLE, null))
    fun save(style: VizStyle) = prefs.edit().putString(KEY_STYLE, style.key).apply()
    var denied: Boolean
        get() = prefs.getBoolean(KEY_DENIED, false)
        set(v) = prefs.edit().putBoolean(KEY_DENIED, v).apply()

    private companion object {
        const val KEY_STYLE = "viz_style"
        const val KEY_DENIED = "viz_mic_denied"
    }
}

/**
 * RECORD_AUDIO flow for the reactive visualizers.
 * Idle -> (first tap on the fan / picking Spectrum or Glow, not granted) -> Explain -> system prompt.
 * A denial is remembered: no automatic prompt afterwards; only [manualRetry] from the picker asks again.
 */
object VizPermission {
    enum class Step { Idle, Explain, System }

    data class State(
        val granted: Boolean = false,
        val denied: Boolean = false,
        val step: Step = Step.Idle,
    )

    /** Tap on the sound bars, or picking a reactive mode. */
    fun onReactiveTap(s: State): State =
        if (s.granted || s.denied || s.step != Step.Idle) s else s.copy(step = Step.Explain)

    /** "Enable" on the explanation, or the picker's retry after a denial. */
    fun manualRetry(s: State): State =
        if (s.granted) s else s.copy(step = Step.Explain)

    /** The explanation was accepted: show the system prompt. */
    fun explainAccepted(s: State): State =
        if (s.step == Step.Explain) s.copy(step = Step.System) else s

    /** The explanation was dismissed without asking the system: back to idle, not counted as a denial. */
    fun explainDismissed(s: State): State = s.copy(step = Step.Idle)

    fun systemResult(s: State, granted: Boolean): State =
        s.copy(granted = granted, denied = if (granted) false else true, step = Step.Idle)

    /** LIVE only when the style reacts, the permission is granted and the Visualizer is running. */
    fun live(style: VizStyle, s: State, engineLive: Boolean): Boolean = style.reactive && s.granted && engineLive
}

/** Glitch schedule and reduce-motion gate for the album art overlay. Pure, so tests can pin it. */
object ArtFx {
    const val SCANLINE_ALPHA = 0.06f

    data class Glitch(val startMs: Long, val durationMs: Long, val seed: Int)

    private fun mix(n: Long): Long {
        var x = n * -0x61c8864680b583ebL + 0x1234567L
        x = x xor (x ushr 33); x *= -0x00ae502812aa7333L
        x = x xor (x ushr 29); x *= -0x3d4d51c2d82b14b1L
        return x xor (x ushr 32)
    }

    private fun unit(n: Long): Double = ((mix(n) ushr 11).toDouble()) / (1L shl 53).toDouble()

    /** Gap before glitch [i], 3000..6000 ms. */
    fun gapMs(i: Int, seed: Int = 7): Long = 3000L + (unit(i * 2L + seed) * 3000.0).toLong()

    /** Length of glitch [i], 60..120 ms. */
    fun durationMs(i: Int, seed: Int = 7): Long = 60L + (unit(i * 2L + 1 + seed) * 60.0).toLong()

    /** Glitch number [i], starting at [startMs] on the schedule (the same one [glitchAt] walks). */
    fun glitch(i: Int, startMs: Long, seed: Int = 7): Glitch = Glitch(startMs, durationMs(i, seed), mix(i.toLong() + seed).toInt())

    /** The glitch active at [timeMs], or null between glitches. */
    fun glitchAt(timeMs: Long, seed: Int = 7): Glitch? {
        if (timeMs < 0) return null
        var t = 0L
        var i = 0
        while (i < 100_000) {
            val start = t + gapMs(i, seed)
            val dur = durationMs(i, seed)
            if (timeMs < start) return null
            if (timeMs < start + dur) return Glitch(start, dur, mix(i.toLong() + seed).toInt())
            t = start + dur
            i++
        }
        return null
    }

    /** One thin horizontal slice: [top] 0..1 down the art, height and offsets in dp. */
    data class Slice(val top: Float, val heightDp: Float, val dxDp: Float, val splitDp: Float)

    /** One or two thin slices (2..5 dp high), displaced 2..5 dp, with a 1..2 dp accent split. Never a filled block. */
    fun slices(g: Glitch): List<Slice> {
        val n = 1 + (unit(g.seed.toLong()) * 2).toInt().coerceIn(0, 1)
        return List(n) { k ->
            val base = g.seed.toLong() * 31 + k * 7
            Slice(
                top = unit(base + 1).toFloat(),
                heightDp = 2f + unit(base + 2).toFloat() * 3f,
                dxDp = (if (unit(base + 3) < 0.5) -1f else 1f) * (2f + unit(base + 4).toFloat() * 3f),
                splitDp = 1f + unit(base + 5).toFloat(),
            )
        }
    }

    /** Motion (drift and glitches) only when animations are on and the screen is visible. */
    fun motionAllowed(animatorScale: Float, reduceMotion: Boolean, visible: Boolean): Boolean =
        animatorScale != 0f && !reduceMotion && visible

    /** Glitches only when motion is allowed. */
    fun glitchAllowed(animatorScale: Float, reduceMotion: Boolean, visible: Boolean): Boolean =
        motionAllowed(animatorScale, reduceMotion, visible)
}

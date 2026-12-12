package com.oni3xe.oniplayer.playback

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import com.oni3xe.oniplayer.data.CustomEq
import com.oni3xe.oniplayer.data.EqBackend
import com.oni3xe.oniplayer.data.EqBackendChoice
import com.oni3xe.oniplayer.data.EqCurve
import com.oni3xe.oniplayer.data.EqSettings
import com.oni3xe.oniplayer.data.EqStore
import com.oni3xe.oniplayer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class EqBand(val centerHz: Int, val level: Int)

data class EqUi(
    val enabled: Boolean,
    val bands: List<EqBand>,
    val minLevel: Int,
    val maxLevel: Int,
    val presets: List<String>,
    val preset: Int,
    /** 10 gains in dB, the curve shown by the graph. */
    val curve: List<Float> = EqCurve.flat(),
    /** Selected built-in curve preset name, or null. */
    val curvePreset: String? = null,
    /** Selected saved custom EQ name, or null. */
    val customName: String? = null,
    val customs: List<CustomEq> = emptyList(),
    /** The curve differs from the selected preset / custom EQ. */
    val modified: Boolean = false,
    val backend: EqBackend = EqBackend.Unavailable,
)

/**
 * Equalizer on the player's audio session (same process as the UI).
 *
 * The 10-band curve drives android.media.audiofx.DynamicsProcessing (API 28+, pre-EQ bands at 31 Hz .. 16 kHz).
 * When that is unavailable or fails, the curve is mapped onto the legacy Equalizer bands; if that fails too the
 * screen shows a disabled state. Off = effect disabled (bypassed). Every change is persisted and re-applied when the
 * session id changes or the service restarts.
 */
object EqEngine {
    private var dp: DynamicsProcessing? = null
    private var eq: Equalizer? = null
    private var store: EqStore? = null
    private var prefs: SharedPreferences? = null
    private var settings = EqSettings()
    private var curveState = CurveState()
    private val _state = MutableStateFlow<EqUi?>(null)
    val state: StateFlow<EqUi?> = _state

    private data class CurveState(
        val curve: List<Float> = EqCurve.flat(),
        val preset: String? = "Flat",
        val custom: String? = null,
        val customs: List<CustomEq> = emptyList(),
    )

    @Synchronized
    fun attach(context: Context, sessionId: Int) {
        release()
        val p = Prefs(context).raw.also { prefs = it }
        val s = store ?: EqStore(p).also { store = it }
        settings = s.load()
        curveState = loadCurve(p)
        if (sessionId == 0) return
        if (Build.VERSION.SDK_INT >= 28) dp = runCatching { openDynamics(sessionId) }.getOrNull()
        if (dp == null) eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        apply()
        if (_state.value == null) publishUnavailable()
    }

    @Synchronized
    fun release() {
        dp?.runCatching { release() }
        dp = null
        eq?.runCatching { release() }
        eq = null
        _state.value = null
    }

    @androidx.annotation.RequiresApi(28)
    private fun openDynamics(sessionId: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, EqCurve.BANDS, false, 0, false, 0, false).build()
        val d = DynamicsProcessing(0, sessionId, cfg)
        // Touch the effect so a device that cannot create it fails here, not later.
        d.getPreEqBandByChannelIndex(0, 0)
        return d
    }

    fun setEnabled(on: Boolean) = update(settings.copy(enabled = on))

    /** Legacy preset index (device presets or [EqSettings.CUSTOM]). */
    fun usePreset(index: Int) = update(settings.copy(preset = index))

    /** Legacy band slider: edits the device band directly (switches to the custom legacy preset). */
    fun setBand(band: Int, level: Int) {
        val e = eq ?: return
        val base = if (settings.custom.size == e.numberOfBands.toInt()) settings.custom else levels(e)
        update(settings.copy(preset = EqSettings.CUSTOM, custom = base.toMutableList().also { it[band] = level }))
    }

    /** Curve: one band moved by the graph. The legacy sliders are left alone. */
    @Synchronized
    fun setCurveBand(band: Int, db: Float) {
        if (band !in 0 until EqCurve.BANDS) return
        curveState = curveState.copy(curve = curveState.curve.toMutableList().also { it[band] = EqCurve.clamp(db) })
        saveCurve()
        apply()
    }

    @Synchronized
    fun selectCurvePreset(name: String) {
        val gains = EqCurve.preset(name) ?: return
        curveState = curveState.copy(curve = gains, preset = EqCurve.PRESETS.first { it.first.equals(name, true) }.first, custom = null)
        saveCurve()
        apply()
    }

    @Synchronized
    fun selectCustom(name: String) {
        val c = curveState.customs.firstOrNull { it.name == name } ?: return
        curveState = curveState.copy(curve = c.gains, preset = null, custom = c.name)
        saveCurve()
        apply()
    }

    /** Saves the current curve as a new custom EQ. Returns an error message or null. */
    @Synchronized
    fun saveCustom(name: String): String? {
        val err = EqCurve.nameError(name, curveState.customs.map { it.name } + EqCurve.PRESETS.map { it.first })
        if (err != null) return err
        val n = name.trim()
        curveState = curveState.copy(customs = curveState.customs + CustomEq(n, curveState.curve), preset = null, custom = n)
        saveCurve()
        apply()
        return null
    }

    @Synchronized
    fun renameCustom(old: String, name: String): String? {
        val err = EqCurve.nameError(name, curveState.customs.map { it.name } + EqCurve.PRESETS.map { it.first }, self = old)
        if (err != null) return err
        val n = name.trim()
        curveState = curveState.copy(
            customs = curveState.customs.map { if (it.name == old) it.copy(name = n) else it },
            custom = if (curveState.custom == old) n else curveState.custom,
        )
        saveCurve()
        apply()
        return null
    }

    @Synchronized
    fun deleteCustom(name: String) {
        curveState = curveState.copy(customs = curveState.customs.filterNot { it.name == name }, custom = if (curveState.custom == name) null else curveState.custom)
        saveCurve()
        apply()
    }

    /** Overwrites the selected custom EQ with the current curve. */
    @Synchronized
    fun updateCustom() {
        val sel = curveState.custom ?: return
        curveState = curveState.copy(customs = curveState.customs.map { if (it.name == sel) it.copy(gains = curveState.curve) else it })
        saveCurve()
        apply()
    }

    @Synchronized
    private fun update(next: EqSettings) {
        settings = next
        store?.save(next)
        apply()
    }

    private fun backend(): EqBackend = EqBackendChoice.choose(Build.VERSION.SDK_INT, dp != null, eq != null)

    private fun publishUnavailable() {
        _state.value = EqUi(settings.enabled, emptyList(), -1500, 1500, emptyList(), EqSettings.CUSTOM, curveState.curve, curveState.preset, curveState.custom, curveState.customs, modified(), EqBackend.Unavailable)
    }

    private fun reference(): List<Float>? = curveState.custom?.let { n -> curveState.customs.firstOrNull { it.name == n }?.gains }
        ?: curveState.preset?.let { EqCurve.preset(it) }

    private fun modified(): Boolean = reference()?.let { !EqCurve.same(it, curveState.curve) } ?: curveState.curve.any { it != 0f }

    private fun apply() {
        val curve = curveState.curve
        val d = dp
        if (d != null) {
            val ok = Build.VERSION.SDK_INT >= 28 && applyDynamics(d, curve)
            if (ok) {
                _state.value = EqUi(
                    settings.enabled, curve.mapIndexed { i, g -> EqBand(EqCurve.FREQS[i], EqCurve.dbToMb(g)) },
                    EqCurve.dbToMb(EqCurve.MIN_DB), EqCurve.dbToMb(EqCurve.MAX_DB), emptyList(), EqSettings.CUSTOM,
                    curve, curveState.preset, curveState.custom, curveState.customs, modified(), EqBackend.Dynamics,
                )
                return
            }
            d.runCatching { release() }
            dp = null
        }
        val e = eq ?: run { if (prefs != null) publishUnavailable(); return }
        runCatching {
            val n = e.numberOfBands.toInt()
            val presets = e.numberOfPresets.toInt()
            val (lo, hi) = e.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
            // The curve wins once the user has touched it; otherwise the legacy preset / sliders behave as before.
            if (curveActive()) {
                val centers = (0 until n).map { e.getCenterFreq(it.toShort()) / 1000 }
                EqCurve.mapToLegacy(curve, centers).forEachIndexed { b, g -> e.setBandLevel(b.toShort(), EqCurve.dbToMb(g).coerceIn(lo, hi).toShort()) }
            } else if (settings.preset in 0 until presets) {
                e.usePreset(settings.preset.toShort())
            } else if (settings.custom.size == n) {
                settings.custom.forEachIndexed { b, l -> e.setBandLevel(b.toShort(), l.coerceIn(lo, hi).toShort()) }
            }
            e.enabled = settings.enabled
            val range = e.bandLevelRange
            _state.value = EqUi(
                enabled = settings.enabled,
                bands = (0 until n).map { EqBand(e.getCenterFreq(it.toShort()) / 1000, e.getBandLevel(it.toShort()).toInt()) },
                minLevel = range[0].toInt(),
                maxLevel = range[1].toInt(),
                presets = (0 until presets).map { e.getPresetName(it.toShort()) },
                preset = if (settings.preset in 0 until presets) settings.preset else EqSettings.CUSTOM,
                curve = curve, curvePreset = curveState.preset, customName = curveState.custom, customs = curveState.customs,
                modified = modified(), backend = EqBackend.Legacy,
            )
        }.onFailure { publishUnavailable() }
    }

    private fun curveActive() = curveState.curve.any { it != 0f } || curveState.custom != null || (curveState.preset != null && curveState.preset != "Flat")

    @androidx.annotation.RequiresApi(28)
    private fun applyDynamics(d: DynamicsProcessing, curve: List<Float>): Boolean = runCatching {
        for (b in 0 until EqCurve.BANDS) {
            val band = d.getPreEqBandByChannelIndex(0, b)
            band.cutoffFrequency = cutoff(b)
            band.gain = if (settings.enabled) curve[b] else 0f
            d.setPreEqBandAllChannelsTo(b, band)
        }
        d.enabled = settings.enabled
    }.isSuccess

    /** Upper cutoff of pre-EQ band [b]: the geometric mean to the next band, and 20 kHz for the last. */
    private fun cutoff(b: Int): Float =
        if (b >= EqCurve.BANDS - 1) 20000f else kotlin.math.sqrt(EqCurve.FREQS[b].toFloat() * EqCurve.FREQS[b + 1])

    private fun levels(e: Equalizer) = (0 until e.numberOfBands).map { e.getBandLevel(it.toShort()).toInt() }

    // ---- persistence (SharedPreferences, JSON)

    private fun saveCurve() {
        val p = prefs ?: return
        val o = JSONObject()
        o.put("curve", JSONArray(curveState.curve))
        o.put("preset", curveState.preset ?: JSONObject.NULL)
        o.put("custom", curveState.custom ?: JSONObject.NULL)
        val arr = JSONArray()
        curveState.customs.forEach { c -> arr.put(JSONObject().put("name", c.name).put("gains", JSONArray(c.gains))) }
        o.put("customs", arr)
        p.edit().putString(KEY_CURVE, o.toString()).apply()
    }

    private fun loadCurve(p: SharedPreferences): CurveState = runCatching {
        val text = p.getString(KEY_CURVE, null) ?: return CurveState()
        val o = JSONObject(text)
        fun gains(a: JSONArray) = List(EqCurve.BANDS) { EqCurve.clamp(a.optDouble(it, 0.0).toFloat()) }
        val customs = ArrayList<CustomEq>()
        val arr = o.optJSONArray("customs") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            customs += CustomEq(c.getString("name"), gains(c.getJSONArray("gains")))
        }
        CurveState(
            curve = gains(o.getJSONArray("curve")),
            preset = if (o.isNull("preset")) null else o.getString("preset"),
            custom = if (o.isNull("custom")) null else o.getString("custom"),
            customs = customs,
        )
    }.getOrDefault(CurveState())

    private const val KEY_CURVE = "eq_curve"
}

package com.oni3xe.oniplayer.playback

import android.content.Context
import android.content.SharedPreferences
import com.oni3xe.oniplayer.data.CustomEq
import com.oni3xe.oniplayer.data.EqBackend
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
    /** Automatic headroom pre-gain applied before EQ (<= 0 dB). */
    val headroomDb: Float = 0f,
    /** Optional peak-protected ReplayGain toggle (off by default). */
    val replayGainEnabled: Boolean = false,
    /** Active ReplayGain dB on the current track (after peak protection). */
    val replayGainActiveDb: Float = 0f,
    /** True when the audio path is bit-transparently bypassed. */
    val bypassed: Boolean = true,
)

/**
 * In-process 32-bit float equalizer & ReplayGain engine wired into Media3's DefaultAudioSink.
 *
 * Replaces Android's system DynamicsProcessing / Equalizer audiofx (which boosted bands with
 * 0 dB headroom and no limiter, causing peaks to clip on +4 dB bass/mid boosts).
 * Every band change is persisted and applied lock-free to [processor].
 */
object EqEngine {
    val processor = FloatEqAudioProcessor()

    private var store: EqStore? = null
    private var prefs: SharedPreferences? = null
    private var settings = EqSettings()
    private var curveState = CurveState()
    private var replayGainEnabled = false
    private var trackReplayGain: ReplayGainInfo? = null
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
        val p = Prefs(context).raw.also { prefs = it }
        val s = store ?: EqStore(p).also { store = it }
        settings = s.load()
        curveState = loadCurve(p)
        replayGainEnabled = p.getBoolean(KEY_REPLAY_GAIN, false)
        apply()
    }

    @Synchronized
    fun release() {
        trackReplayGain = null
        processor.updateConfig(EqCurve.flat(), eqEnabled = false, replayGainDb = 0f, replayGainPeak = null, replayGainEnabled = false)
        _state.value = null
    }

    fun setEnabled(on: Boolean) = update(settings.copy(enabled = on))

    @Synchronized
    fun setReplayGainEnabled(on: Boolean) {
        replayGainEnabled = on
        prefs?.edit()?.putBoolean(KEY_REPLAY_GAIN, on)?.apply()
        apply()
    }

    @Synchronized
    fun setTrackReplayGain(info: ReplayGainInfo?) {
        trackReplayGain = info
        apply()
    }

    /** Legacy preset index (kept for API compatibility). */
    fun usePreset(index: Int) = update(settings.copy(preset = index))

    /** Legacy band slider (mapped directly onto the 10-band curve when in range). */
    fun setBand(band: Int, level: Int) {
        if (band in 0 until EqCurve.BANDS) setCurveBand(band, EqCurve.mbToDb(level))
    }

    /** Curve: one band moved by the graph. */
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

    private fun reference(): List<Float>? = curveState.custom?.let { n -> curveState.customs.firstOrNull { it.name == n }?.gains }
        ?: curveState.preset?.let { EqCurve.preset(it) }

    private fun modified(): Boolean = reference()?.let { !EqCurve.same(it, curveState.curve) } ?: curveState.curve.any { it != 0f }

    private fun apply() {
        val curve = curveState.curve
        val rg = trackReplayGain
        val plan = processor.updateConfig(
            curve = curve,
            eqEnabled = settings.enabled,
            replayGainDb = rg?.gainDb ?: 0f,
            replayGainPeak = rg?.peak,
            replayGainEnabled = replayGainEnabled,
        )
        _state.value = EqUi(
            enabled = settings.enabled,
            bands = curve.mapIndexed { i, g -> EqBand(EqCurve.FREQS[i], EqCurve.dbToMb(g)) },
            minLevel = EqCurve.dbToMb(EqCurve.MIN_DB),
            maxLevel = EqCurve.dbToMb(EqCurve.MAX_DB),
            presets = emptyList(),
            preset = EqSettings.CUSTOM,
            curve = curve,
            curvePreset = curveState.preset,
            customName = curveState.custom,
            customs = curveState.customs,
            modified = modified(),
            backend = EqBackend.FloatDsp,
            headroomDb = plan.eqPreampDb,
            replayGainEnabled = replayGainEnabled,
            replayGainActiveDb = plan.replayGainDb,
            bypassed = plan.bypassed,
        )
    }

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
    private const val KEY_REPLAY_GAIN = "replay_gain_enabled"
}

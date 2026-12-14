package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.EqCurve
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

private fun freqLabel(hz: Int) = if (hz >= 1000) (hz / 1000).toString() + "k" else hz.toString()

/**
 * 10-band graphical EQ: draggable square handles joined by a smooth monotone curve, dB scale, frequency labels,
 * grid and a 0 dB line. Haptic tick when a handle crosses a whole dB. Each band is adjustable through accessibility.
 */
@Composable
fun EqCurveGraph(curve: List<Float>, enabled: Boolean, onBand: (Int, Float) -> Unit, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 230.dp) {
    val t = CybrTheme.tokens
    val haptic = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onBand)
    var active by remember { mutableIntStateOf(-1) }
    val accent = t.colors.red
    val line = if (enabled) t.colors.cyan else t.colors.disabled
    val handle = if (enabled) accent else t.colors.disabled
    Canvas(
        modifier.fillMaxWidth().height(height)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { pos ->
                    val geo = Geo(size.width.toFloat(), size.height.toFloat(), density)
                    val b = geo.nearest(pos.x)
                    change(b, geo.dbAt(pos.y))
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { pos ->
                        val geo = Geo(size.width.toFloat(), size.height.toFloat(), density)
                        active = geo.nearest(pos.x)
                        change(active, geo.dbAt(pos.y))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 },
                ) { ch, _ ->
                    ch.consume()
                    if (active >= 0) {
                        val geo = Geo(size.width.toFloat(), size.height.toFloat(), density)
                        val before = current.getOrElse(active) { 0f }
                        val next = geo.dbAt(ch.position.y)
                        if (next.roundToInt() != before.roundToInt()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        change(active, next)
                    }
                }
            },
    ) {
        val geo = Geo(size.width, size.height, density)
        val grid = t.colors.redDeep.copy(alpha = 0.8f)
        // horizontal dB lines
        for (db in listOf(12, 6, 0, -6, -12)) {
            val y = geo.yOf(db.toFloat())
            drawLine(if (db == 0) t.colors.cyanDim else grid, Offset(geo.left, y), Offset(geo.right, y), if (db == 0) 1.5.dp.toPx() else 1f)
            val txt = measurer.measure((if (db > 0) "+" else "") + db, style = t.type.data.copy(fontSize = androidx.compose.ui.unit.TextUnit(8f, androidx.compose.ui.unit.TextUnitType.Sp)))
            drawText(txt, t.colors.textMuted, Offset(geo.left - txt.size.width - 4.dp.toPx(), y - txt.size.height / 2))
        }
        for (b in 0 until EqCurve.BANDS) {
            val x = geo.xOf(b)
            drawLine(grid, Offset(x, geo.top), Offset(x, geo.bottom), 1f)
            val txt = measurer.measure(freqLabel(EqCurve.FREQS[b]), style = t.type.data.copy(fontSize = androidx.compose.ui.unit.TextUnit(8f, androidx.compose.ui.unit.TextUnitType.Sp)))
            drawText(txt, t.colors.textMuted, Offset(x - txt.size.width / 2, geo.bottom + 4.dp.toPx()))
        }
        // smooth curve through the handles, sampled densely
        val path = Path()
        val xs = FloatArray(EqCurve.BANDS) { log10(EqCurve.FREQS[it].toFloat()) }
        val ys = FloatArray(EqCurve.BANDS) { curve.getOrElse(it) { 0f } }
        val steps = 160
        for (s in 0..steps) {
            val lx = xs[0] + (xs[EqCurve.BANDS - 1] - xs[0]) * s / steps
            val v = EqCurve.interpolate(xs, ys, lx)
            val x = geo.left + (geo.right - geo.left) * s / steps
            val y = geo.yOf(v)
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(2.dp.toPx()))
        for (b in 0 until EqCurve.BANDS) {
            val c = Offset(geo.xOf(b), geo.yOf(curve.getOrElse(b) { 0f }))
            val h = 6.dp.toPx()
            drawRect(t.colors.bg, Offset(c.x - h, c.y - h), Size(2 * h, 2 * h))
            drawRect(if (b == active) t.colors.cyanBright else handle, Offset(c.x - h, c.y - h), Size(2 * h, 2 * h), style = Stroke(2.dp.toPx()))
            drawRect(if (b == active) t.colors.cyanBright else handle, Offset(c.x - 1.5.dp.toPx(), c.y - 1.5.dp.toPx()), Size(3.dp.toPx(), 3.dp.toPx()))
        }
    }
}

/** Plot geometry in px. */
private class Geo(w: Float, h: Float, density: Float) {
    val left = 30f * density
    val right = w - 12f * density
    val top = 10f * density
    val bottom = h - 20f * density

    fun xOf(b: Int) = left + (right - left) * b / (EqCurve.BANDS - 1)
    fun yOf(db: Float) = top + (EqCurve.MAX_DB - db) / (EqCurve.MAX_DB - EqCurve.MIN_DB) * (bottom - top)
    fun dbAt(y: Float): Float {
        val db = EqCurve.MAX_DB - (y - top) / (bottom - top) * (EqCurve.MAX_DB - EqCurve.MIN_DB)
        return (EqCurve.clamp(db) * 2).roundToInt() / 2f
    }

    fun nearest(x: Float): Int = (0 until EqCurve.BANDS).minByOrNull { abs(xOf(it) - x) } ?: 0
}

/** Accessibility rows: one adjustable node per band. */
@Composable
fun EqBandSemantics(band: Int, db: Float, enabled: Boolean, onBand: (Int, Float) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(
        modifier.semantics {
            contentDescription = freqLabel(EqCurve.FREQS[band]) + " Hz band"
            stateDescription = "%+.1f dB".format(db) + if (enabled) "" else ", disabled"
            progressBarRangeInfo = ProgressBarRangeInfo(db, EqCurve.MIN_DB..EqCurve.MAX_DB)
            if (enabled) setProgress { v -> onBand(band, EqCurve.clamp(v)); true }
        },
    )
}

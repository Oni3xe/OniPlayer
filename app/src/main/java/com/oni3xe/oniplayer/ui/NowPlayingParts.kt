package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.playback.VisualFeed
import kotlin.math.sqrt


/** Which spectrum the Now Playing screen draws. */
enum class SpectrumMode { Live, Simulated, Frozen, Still }

/**
 * Frame clock for the simulated spectrum: ticks while [running], pinned to [pinnedMs] when given
 * (screenshots), still under reduce motion (the caller passes running = false). The returned state is
 * read only inside draw lambdas, so a tick redraws and never recomposes.
 */
@Composable
fun rememberSpectrumClock(running: Boolean, pinnedMs: Long?, paneActive: State<Boolean> = AlwaysActive): LongState {
    val now = remember { mutableLongStateOf(pinnedMs ?: 0L) }
    LaunchedEffect(running, pinnedMs) {
        if (pinnedMs != null) { now.longValue = pinnedMs; return@LaunchedEffect }
        if (!running) return@LaunchedEffect
        // Frames are driven only while the pane overlaps the pager's viewport. The flag is read here, in the effect,
        // so a pane sliding in or out is not recomposed.
        snapshotFlow { paneActive.value }.collectLatest { on ->
            var last = 0L
            while (on) {
                withFrameMillis { ms ->
                    if (ms - last >= 33) { now.longValue = ms; last = ms }
                }
            }
        }
    }
    return now
}

/**
 * The visualizer: [Spectrum.BANDS] dashed bands radiating from an origin hidden under the album art, fanning out to
 * the right frame edge, over dim rails, with peak caps. The layout comes from [FanGeometry]: at the art's right edge
 * the bands span exactly the art height, and the top band's outer edge ends at [cornerY] (the tab bar's bottom) on the
 * right edge. It draws no text: [description] is only the accessibility state; the caller shows any caption off the bars.
 *
 * The geometry, brush, envelope and dash effects are built once per size (drawWithCache); a frame only reads [frame]
 * in the draw phase and draws the lines.
 */
@Composable
fun SpectrumFan(
    frame: VizFrame,
    mode: SpectrumMode,
    artLeft: Float,
    artTop: Float,
    artSize: Float,
    cornerY: Float,
    description: String,
    glow: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val t = CybrTheme.tokens
    val dim = mode == SpectrumMode.Frozen
    Box(
        modifier
            .graphicsLayer()
            .semantics { contentDescription = "Spectrum"; stateDescription = description }
            .drawWithCache {
                if (artSize <= 0f) return@drawWithCache onDrawBehind { }
                // The envelope is the stroke's outer edge; the wider glow is clipped to it so it never draws past the stroke.
                val g = FanGeometry.compute(artLeft.dp.toPx(), artTop.dp.toPx(), artSize.dp.toPx(), size.width, cornerY.dp.toPx(), Spectrum.BANDS)
                val n = g.bands.size
                val x1 = size.width
                if (x1 - g.artRight < 8.dp.toPx()) return@drawWithCache onDrawBehind { }
                val brush = if (dim) Brush.horizontalGradient(
                    0f to t.colors.redDim.copy(alpha = 0.35f), 0.5f to t.colors.redDim.copy(alpha = 0.8f), 1f to t.colors.redDeep, startX = g.artRight, endX = x1,
                ) else Brush.horizontalGradient(
                    0f to t.colors.red.copy(alpha = 0.35f), 0.35f to t.colors.red, 0.7f to t.colors.redBright, 0.88f to t.colors.cyanBright, 1f to t.colors.cyan, startX = g.artRight, endX = x1,
                )
                val envelope = Path().apply {
                    val pts = g.envelope()
                    moveTo(pts[0].first, pts[0].second)
                    for (k in 1 until pts.size) lineTo(pts[k].first, pts[k].second)
                    close()
                }
                val dashes = Array(n) { i ->
                    val b = g.bands[i]
                    val len = sqrt((b.ex - b.sx) * (b.ex - b.sx) + (b.ey - b.sy) * (b.ey - b.sy))
                    val pitch = b.stroke / 0.56f
                    // Phase the dashes so the pattern ends in the middle of an on dash: the band reaches its end point.
                    val on = pitch * 0.7f
                    PathEffect.dashPathEffect(floatArrayOf(on, pitch * 0.24f), on / 2 - len)
                }
                val rail = t.colors.redDeep.copy(alpha = 0.7f)
                val glowColor = t.colors.red.copy(alpha = 0.18f)
                val cap = 2.2.dp.toPx()
                onDrawBehind {
                    val levels = frame.levels(mode)
                    val peaks = frame.peaks(mode)
                    for (i in 0 until n) {
                        val b = g.bands[i]
                        val dx = b.ex - b.sx
                        val dy = b.ey - b.sy
                        val len = sqrt(dx * dx + dy * dy)
                        val ux = dx / len
                        val uy = dy / len
                        val sw = b.stroke
                        val s = Offset(b.sx, b.sy)
                        val e = Offset(b.ex, b.ey)
                        drawLine(rail, s, e, sw, pathEffect = dashes[i])
                        val a = levels.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                        val end = Offset(b.sx + ux * len * a, b.sy + uy * len * a)
                        if (glow) clipPath(envelope) { drawLine(glowColor, s, end, sw * GLOW_SCALE, cap = StrokeCap.Butt) }
                        drawLine(brush, s, end, sw, pathEffect = dashes[i])
                        val pk = (peaks?.getOrNull(i) ?: (a + 0.07f)).coerceIn(0f, 1f)
                        val p = Offset(b.sx + ux * len * pk, b.sy + uy * len * pk)
                        drawLine(if (dim) t.colors.cyanDim else t.colors.cyanBright, p, Offset(p.x + ux * cap, p.y + uy * cap), sw)
                    }
                }
            },
    )
}

/**
 * Custom waveform seek bar (not a Material slider): played columns in red, a tick ruler with a
 * progress rail, and a cyan playhead with a glow. Tap or drag; [onCommit] fires on release with
 * the fraction. Exposes progress semantics with a set-progress action.
 */
@Composable
fun WaveSeekBar(
    fraction: Float,
    seed: String,
    paused: Boolean,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDrag: ((Float?) -> Unit)? = null,
    description: String = "Seek",
) {
    val t = CybrTheme.tokens
    var dragging by remember { mutableStateOf<Float?>(null) }
    val commit by rememberUpdatedState(onCommit)
    val preview by rememberUpdatedState(onDrag)
    val shown = (dragging ?: fraction).coerceIn(0f, 1f)
    val padH = 8.dp
    Box(
        modifier
            .height(64.dp)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                setProgress { v -> commit(v.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) {
                detectTapGestures { commit(SeekMath.fraction(it.x, size.width.toFloat(), padH.toPx(), padH.toPx())) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = SeekMath.fraction(it.x, size.width.toFloat(), padH.toPx(), padH.toPx()); preview?.invoke(dragging) },
                    onDragEnd = { dragging?.let(commit); dragging = null; preview?.invoke(null) },
                    onDragCancel = { dragging = null; preview?.invoke(null) },
                ) { change, _ ->
                    change.consume()
                    dragging = SeekMath.fraction(change.position.x, size.width.toFloat(), padH.toPx(), padH.toPx()).also { f -> preview?.invoke(f) }
                }
            },
    ) {
        val cols = remember(seed) { Waveform.columns(seed, 78) }
        Canvas(Modifier.matchParentSize()) {
            val x = padH.toPx()
            val w = size.width - 2 * x
            val base = size.height * 0.42f
            val maxH = size.height * 0.62f
            val cw = w / cols.size
            val played = SeekMath.playedColumns(shown, cols.size)
            val playColor = if (paused) t.colors.redDim else t.colors.red
            for (c in cols.indices) {
                val hh = maxH * cols[c]
                drawRect(if (c < played) playColor else t.colors.redDeep, Offset(x + c * cw, base - hh / 2), Size((cw - 1.3.dp.toPx()).coerceAtLeast(1f), hh))
            }
            val rail = base + maxH / 2 + 6.dp.toPx()
            drawRect(t.colors.redDeep, Offset(x, rail), Size(w, 1.dp.toPx()))
            for (k in 0..8) drawRect(t.colors.redDim, Offset(x + w * k / 8, rail - 3.dp.toPx()), Size(1.dp.toPx(), (if (k % 4 == 0) 7 else 4).dp.toPx()))
            drawRect(playColor, Offset(x, rail - 1.dp.toPx()), Size(w * shown, 3.dp.toPx()))
            val hx = x + w * shown
            val hc = if (paused) t.colors.cyanDim else t.colors.cyan
            if (!paused) drawRect(t.colors.cyan.copy(alpha = 0.25f), Offset(hx - 3.dp.toPx(), 2.dp.toPx()), Size(6.dp.toPx(), rail))
            drawRect(hc, Offset(hx - 1.dp.toPx(), 2.dp.toPx()), Size(2.dp.toPx(), rail + 2.dp.toPx()))
            val tri = Path().apply {
                moveTo(hx - 6.dp.toPx(), rail + 4.dp.toPx()); lineTo(hx + 6.dp.toPx(), rail + 4.dp.toPx()); lineTo(hx, rail - 3.dp.toPx()); close()
            }
            drawPath(tri, hc)
        }
    }
}

/** Two-digit clock: 02:14, 1:02:14. */
fun formatClock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** "EDIT 2D" style age: NOW, 5H, 2D, 3W, 4M, 2Y; "-" when unknown. */
fun ageLabel(now: Long, then: Long): String {
    if (then <= 0) return "-"
    val m = ((now - then).coerceAtLeast(0)) / 60_000
    return when {
        m < 60 -> "NOW"
        m < 60 * 24 -> "" + (m / 60) + "H"
        m < 60 * 24 * 7 -> "" + (m / (60 * 24)) + "D"
        m < 60 * 24 * 30 -> "" + (m / (60 * 24 * 7)) + "W"
        m < 60 * 24 * 365 -> "" + (m / (60 * 24 * 30)) + "M"
        else -> "" + (m / (60 * 24 * 365)) + "Y"
    }
}

/** Glow width relative to the band stroke. */
internal const val GLOW_SCALE = 2.2f

/**
 * Glow: a dynamic accent gradient anchored at the album art's right edge, reaching further right and getting
 * brighter with the live volume ([VisualFeed.glow]), eased with attack/release so it breathes with the music.
 * Stays within the fan area and draws under the art. The eased level advances inside the draw, so frames
 * invalidate drawing only. [running] keeps its own ~30 fps clock going while the feed is live, so the
 * easing is smooth between the ~20 Hz feed frames.
 */
@Composable
fun EdgeGlow(
    frame: VizFrame,
    mode: SpectrumMode,
    artTop: Float,
    artSize: Float,
    running: Boolean,
    pinnedMs: Long?,
    description: String,
    modifier: Modifier = Modifier,
    paneActive: State<Boolean> = AlwaysActive,
) {
    val t = CybrTheme.tokens
    val clock = rememberSpectrumClock(running = running, pinnedMs = pinnedMs, paneActive = paneActive)
    val state = remember { GlowState() }
    val accent = t.colors.red
    Box(
        modifier
            .graphicsLayer()
            .semantics { contentDescription = "Glow"; stateDescription = description }
            .drawBehind {
                val top = artTop.dp.toPx()
                val h = artSize.dp.toPx()
                if (h <= 0f) return@drawBehind
                val x1 = size.width
                // Origin hides behind the art's chamfered bottom-end corner: start inside the cut, under the art.
                val cut = ART_CUT_DP.dp.toPx()
                val x0 = (h - cut).coerceAtLeast(0f)
                val artRight = h
                if (x1 - artRight < 8.dp.toPx()) return@drawBehind
                @Suppress("UNUSED_EXPRESSION") clock.longValue
                val target = VisualFeed.volume(frame.levels(mode))
                val v = if (pinnedMs != null) target else state.step(target)
                val look = VisualFeed.glow(v)
                val end = artRight + (x1 - artRight) * look.reach
                val bloom = 10.dp.toPx() + 22.dp.toPx() * look.brightness
                // Exactly the art's height, from its top to its bottom.
                clipRect(left = x0, top = top, right = x1, bottom = top + h) {
                    drawRect(
                        Brush.horizontalGradient(
                            0f to accent.copy(alpha = 0.28f * look.brightness),
                            1f to accent.copy(alpha = 0f),
                            startX = x0, endX = (end + bloom).coerceAtMost(x1),
                        ),
                        Offset(x0, top), Size(((end + bloom).coerceAtMost(x1) - x0), h),
                    )
                    drawRect(
                        Brush.horizontalGradient(
                            0f to accent.copy(alpha = 0.9f * look.brightness),
                            1f to accent.copy(alpha = 0f),
                            startX = x0, endX = end,
                        ),
                        Offset(x0, top), Size((end - x0).coerceAtLeast(0f), h),
                    )
                }
            },
    )
}

/** Chamfer of the album art (NowArt uses CutShape(18.dp)). */
internal const val ART_CUT_DP = 18f

/** Draw-only eased volume: fast attack, slow release. */
class GlowState {
    private var level = 0f
    fun step(target: Float): Float {
        level = VisualFeed.ease(level, target)
        return level
    }
}

/**
 * Vertical waveform in the fan area, right of the art: [outline] draws the mirrored outline, otherwise bars.
 * The columns come from the live feed's FFT band levels mapped to the vertical layout (see [VisualFeed]); they are
 * computed in the draw phase from [frame].
 */
@Composable
fun WaveVisual(
    frame: VizFrame,
    mode: SpectrumMode,
    artTop: Float,
    artSize: Float,
    outline: Boolean,
    modifier: Modifier = Modifier,
) {
    val t = CybrTheme.tokens
    // Previous frame, for the outline's thin echo line.
    val echo = remember { WaveEcho() }
    val up = remember { Path() }
    val down = remember { Path() }
    Box(
        modifier
            .graphicsLayer()
            .semantics { contentDescription = if (outline) "Waveform outline" else "Waveform bars" }
            .drawBehind {
                val levels = frame.levels(mode)
                val columns = if (outline) VisualFeed.outline(levels) else VisualFeed.bars(frame.smoothed(), 20)
                val top = artTop.dp.toPx()
                val h = artSize.dp.toPx()
                if (h <= 0f || columns.isEmpty()) return@drawBehind
                val cy = top + h / 2
                val x0 = h + 6.dp.toPx()
                val x1 = size.width - 2.dp.toPx()
                val n = columns.size
                val step = (x1 - x0) / n
                // Lower max height: the tallest column reaches 60% of the art height, centred, so it stays inside the art.
                val maxHalf = h * WAVE_MAX_FRACTION / 2
                // Everything stays between the art's top and bottom.
                clipRect(left = h, top = top, right = size.width, bottom = top + h) {
                    if (outline) {
                        fun contour(cols: FloatArray, dy: Float) {
                            up.rewind()
                            down.rewind()
                            for (i in cols.indices) {
                                val x = x0 + step * (i + 0.5f)
                                val a = cols[i].coerceIn(0f, 1f) * maxHalf
                                if (i == 0) { up.moveTo(x, cy - a + dy); down.moveTo(x, cy + a + dy) } else { up.lineTo(x, cy - a + dy); down.lineTo(x, cy + a + dy) }
                            }
                        }
                        // Previous frame when there is one, otherwise the current contour, so the echo shows on the first frame too.
                        (echo.prev?.takeIf { it.size == n } ?: columns).let { prev ->
                            contour(prev, 2.dp.toPx())
                            drawPath(up, t.colors.cyan.copy(alpha = 0.45f), style = Stroke(0.75.dp.toPx()))
                            drawPath(down, t.colors.cyan.copy(alpha = 0.30f), style = Stroke(0.75.dp.toPx()))
                        }
                        contour(columns, 0f)
                        drawPath(up, t.colors.red, style = Stroke(1.5.dp.toPx()))
                        drawPath(down, t.colors.red.copy(alpha = 0.8f), style = Stroke(1.5.dp.toPx()))
                        echo.prev = columns.copyOf()
                    } else {
                        // Wider bars, fewer of them, one accent colour.
                        val w = (step * 0.72f).coerceAtLeast(1f)
                        for (i in 0 until n) {
                            val x = x0 + step * (i + 0.5f)
                            val a = columns[i].coerceIn(0f, 1f) * maxHalf
                            drawLine(t.colors.red, Offset(x, cy - a), Offset(x, cy + a), w)
                        }
                    }
                    drawLine(t.colors.cyan.copy(alpha = 0.5f), Offset(x0, cy), Offset(x1, cy), 1f)
                }
            },
    )
}

/** Previous outline frame for the echo line. Not snapshot state: it never triggers recomposition. */
class WaveEcho {
    var prev: FloatArray? = null
}

/** Tallest waveform column as a fraction of the art height. */
internal const val WAVE_MAX_FRACTION = 0.6f

/** Gap between the thumbnail's frame and the horizontal bars, and between the bars and the window's right frame (dp). */
internal const val HBARS_GAP_DP = 6f

/** Padding between two horizontal bars (dp). */
internal const val HBARS_PAD_DP = 3f

/**
 * Horizontal bars: [HBarsGeometry.BANDS] solid level rectangles in the theme's main colour, one per frequency band
 * (bass on top), growing left to right beside the thumbnail. They span from the thumbnail's top-right corner to the
 * right-side clip corner, start a few px off its frame and stop a small buffer short of the window frame. Each sits
 * on a dim rail that marks its full length, with a thin peak cap; paused dims the lot. Geometry is cached per size;
 * a frame reads [frame] in the draw phase only.
 */
@Composable
fun HorizontalBars(
    frame: VizFrame,
    mode: SpectrumMode,
    artTop: Float,
    artSize: Float,
    description: String,
    modifier: Modifier = Modifier,
) {
    val t = CybrTheme.tokens
    val dim = mode == SpectrumMode.Frozen
    Box(
        modifier
            .graphicsLayer()
            .semantics { contentDescription = "Horizontal bars"; stateDescription = description }
            .drawWithCache {
                val bars = HBarsGeometry.layout(
                    artRight = artSize.dp.toPx(), windowWidth = size.width, artTop = artTop.dp.toPx(), artSize = artSize.dp.toPx(),
                    cut = ART_CUT_DP.dp.toPx(), gapLeft = HBARS_GAP_DP.dp.toPx(), gapRight = HBARS_GAP_DP.dp.toPx(), pad = HBARS_PAD_DP.dp.toPx(),
                )
                val rail = t.colors.redDeep.copy(alpha = 0.55f)
                val fill = if (dim) t.colors.redDim else t.colors.red
                val capColor = if (dim) t.colors.cyanDim else t.colors.cyanBright
                val capW = 2.dp.toPx().coerceAtLeast(2f)
                onDrawBehind {
                    if (bars.isEmpty()) return@onDrawBehind
                    val levels = VisualFeed.group(frame.levels(mode), bars.size)
                    val peaks = frame.peaks(mode)?.let { VisualFeed.group(it, bars.size) }
                    for (i in bars.indices) {
                        val b = bars[i]
                        val h = b.bottom - b.top
                        drawRect(rail, Offset(b.left, b.top), Size(b.width, h))
                        val lv = levels[i].coerceIn(0f, 1f)
                        val x = b.fillRight(lv)
                        if (x > b.left) drawRect(fill, Offset(b.left, b.top), Size(x - b.left, h))
                        val pk = (peaks?.getOrNull(i) ?: lv).coerceIn(0f, 1f)
                        val cx = b.fillRight(pk).coerceAtMost(b.right - capW)
                        if (pk > lv + 0.02f) drawRect(capColor, Offset(cx, b.top), Size(capW, h))
                    }
                }
            },
    )
}

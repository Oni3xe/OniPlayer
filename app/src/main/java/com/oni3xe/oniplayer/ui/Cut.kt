package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.HudPress
import com.oni3xe.chromekit.PressPhase
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.CybrTheme

/*
 * OniPlayer's own control chrome (design v1): straight 45-degree cuts on the top-start and bottom-end
 * corners (the kit rule, never rounded, never one cut), 1dp frames, glow only when pressed or for the
 * primary control. Every control presses through the kit's hudPress: 140ms latch, phosphor step-off
 * (skipped under reduce motion) and a KEYBOARD_TAP haptic.
 */

/** Outline of a box with [cut] off the top-start and bottom-end corners (mirrored in RTL), inset by [inset]. */
fun cutPath(size: Size, cut: Float, inset: Float = 0f, rtl: Boolean = false): Path {
    val w = size.width
    val h = size.height
    val c = cut.coerceAtMost(minOf(w, h) / 2)
    val i = inset
    return Path().apply {
        if (!rtl) {
            moveTo(c + i, i); lineTo(w - i, i); lineTo(w - i, h - c - i); lineTo(w - c - i, h - i); lineTo(i, h - i); lineTo(i, c + i)
        } else {
            moveTo(i, i); lineTo(w - c - i, i); lineTo(w - i, c + i); lineTo(w - i, h - i); lineTo(c + i, h - i); lineTo(i, h - c - i)
        }
        close()
    }
}

/** The cut outline as a [Shape], for clipping content (art, covers) to a framed cut box. */
class CutShape(private val cut: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(cutPath(size, with(density) { cut.toPx() }, rtl = layoutDirection == LayoutDirection.Rtl))
}

/** Fill, 1dp frame (dashed when [dashed]) and an optional soft glow, all on the cut outline. */
fun Modifier.cutFrame(
    cut: Dp,
    frame: Color,
    fill: Color = Color.Transparent,
    glow: Color? = null,
    dashed: Boolean = false,
    stroke: Dp = Tokens.Shape.BORDER_DP.dp,
): Modifier = drawBehind {
    val rtl = layoutDirection == LayoutDirection.Rtl
    val c = cut.toPx()
    if (glow != null) {
        Tokens.Glow.STROKES_DP.forEachIndexed { i, o ->
            val off = o.dp.toPx()
            val p = cutPath(Size(size.width + 2 * off, size.height + 2 * off), c + off * 0.4f, rtl = rtl)
            p.translate(Offset(-off, -off))
            drawPath(p, glow.copy(alpha = Tokens.Glow.ALPHA[i]), style = Stroke(stroke.toPx() * 2))
        }
    }
    if (fill.alpha > 0f) drawPath(cutPath(size, c, rtl = rtl), fill)
    val b = stroke.toPx()
    val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
    drawPath(cutPath(size, c, b / 2, rtl), frame, style = Stroke(b, pathEffect = effect))
}

/** Colours of a control in its press state (disabled > pressed > decay > selected/filled > normal). */
data class CutLook(val content: Color, val fill: Color, val frame: Color, val glow: Color?, val dashed: Boolean = false)

@Composable
fun cutLook(press: HudPress, enabled: Boolean, selected: Boolean, filled: Boolean, accent: Color? = null): CutLook {
    val c = CybrTheme.tokens.colors
    val a = accent ?: c.red
    return when {
        !enabled -> CutLook(c.disabled, Color.Transparent, c.disabled, null, dashed = true)
        press.phase == PressPhase.Pressed -> CutLook(c.bg, c.red, c.redBright, c.red)
        press.phase == PressPhase.Decay -> CutLook(c.red, c.redDeep, c.redDim, null)
        filled -> CutLook(c.bg, a, a, a.copy(alpha = 0.8f))
        selected -> CutLook(c.cyan, c.cyanDeep, c.cyan, null)
        else -> CutLook(a, c.scrim.copy(alpha = 0.55f), if (accent != null) accent.copy(alpha = 0.75f) else c.redDim, null)
    }
}

/**
 * A chamfered icon control (transport buttons, favourite). [glyph] draws the icon in the colour it
 * is given. [caption] is the small mono label under it ("SHUF", "RPT-ALL").
 */
@Composable
fun CutIconButton(
    contentDescription: String,
    size: DpSize,
    cut: Dp,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    filled: Boolean = false,
    enabled: Boolean = true,
    accent: Color? = null,
    caption: String? = null,
    captionColor: Color? = null,
    state: String? = null,
    press: HudPress = rememberHudPress(),
    onClick: () -> Unit,
    glyph: DrawScope.(Color) -> Unit,
) {
    val t = CybrTheme.tokens
    val look = cutLook(press, enabled, selected, filled, accent)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            Modifier
                .size(size)
                .semantics {
                    this.contentDescription = contentDescription
                    if (state != null) stateDescription = state
                    this.selected = selected
                }
                .hudPress(press, enabled, Role.Button, pulseGlitch = true, onClick = onClick)
                .cutFrame(cut, look.frame, look.fill, look.glow, look.dashed)
                .drawBehind { glyph(look.content) },
        )
        if (caption != null) Text(caption, style = t.type.data.copy(fontSize = t.type.data.fontSize * 0.72f), color = captionColor ?: look.frame, maxLines = 1)
    }
}

/**
 * A chamfered text command. [bracket] draws "[ LABEL ]" (secondary commands); primary commands
 * ([filled]) read plain. Height 40dp visual in a 48dp touch target unless [height] says otherwise.
 * [fillCell] makes the button fill the width it is given (a weighted cell in a toolbar row), so
 * buttons in one row line up edge to edge instead of hugging their text.
 */
@Composable
fun CutButton(
    label: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    bracket: Boolean = !filled,
    accent: Color? = null,
    height: Dp = 40.dp,
    cut: Dp = 7.dp,
    minWidth: Dp = 0.dp,
    style: TextStyle? = null,
    contentDescription: String? = null,
    fillCell: Boolean = false,
    press: HudPress = rememberHudPress(),
    onClick: () -> Unit,
) {
    val t = CybrTheme.tokens
    val look = cutLook(press, enabled, selected, filled, accent)
    val fill = if (fillCell) Modifier.fillMaxWidth() else Modifier
    val text = if (bracket) "[ " + label.uppercase() + " ]" else label.uppercase()
    Box(
        modifier
            .then(fill)
            .heightIn(min = maxOf(height, Tokens.Layout.BUTTON_TOUCH_HEIGHT_DP.dp))
            .widthIn(min = minWidth)
            .semantics {
                this.contentDescription = contentDescription ?: label
                this.selected = selected
            }
            .hudPress(press, enabled, Role.Button, pulseGlitch = true, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            fill.heightIn(min = height).widthIn(min = minWidth).cutFrame(cut, look.frame, look.fill, look.glow, look.dashed).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = style ?: t.type.label, color = look.content, maxLines = 1, softWrap = false)
        }
    }
}

/** A filter / suggestion chip: small cut button, cyan when [selected]. */
@Composable
fun CutChip(label: String, selected: Boolean, modifier: Modifier = Modifier, accent: Color? = null, contentDescription: String? = null, fillCell: Boolean = false, onClick: () -> Unit) {
    val t = CybrTheme.tokens
    CutButton(
        label, modifier, selected = selected, bracket = false, accent = accent, height = 32.dp, cut = 6.dp,
        style = t.type.label.copy(fontSize = t.type.label.fontSize * 0.86f), contentDescription = contentDescription, fillCell = fillCell, onClick = onClick,
    )
}

/** Row weight for a chip that must fit its row (chip rows never scroll sideways): text length plus padding. */
fun chipWeight(label: String): Float = label.length + 3f

/** Square HUD checkbox with its label; the whole row toggles. */
@Composable
fun HudCheck(label: String, checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onToggle: (Boolean) -> Unit) {
    val t = CybrTheme.tokens
    val press = rememberHudPress()
    Row(
        modifier
            .heightIn(min = Tokens.Layout.BUTTON_TOUCH_HEIGHT_DP.dp)
            .semantics {
                contentDescription = label
                stateDescription = if (checked) "On" else "Off"
            }
            .hudPress(press, enabled, Role.Checkbox) { onToggle(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.spacing.l),
    ) {
        val on = checked && enabled
        Box(
            Modifier.size(20.dp).drawBehind {
                val b = 1.dp.toPx()
                if (on) drawRect(t.colors.cyan) else drawRect(
                    if (enabled) t.colors.redDim else t.colors.disabled, Offset(b / 2, b / 2), Size(size.width - b, size.height - b),
                    style = Stroke(b, pathEffect = if (enabled) null else PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
                )
                if (on) {
                    val p = Path().apply {
                        moveTo(size.width * 0.22f, size.height * 0.52f); lineTo(size.width * 0.42f, size.height * 0.72f); lineTo(size.width * 0.8f, size.height * 0.3f)
                    }
                    drawPath(p, t.colors.bg, style = Stroke(2.4.dp.toPx()))
                }
            },
        )
        Text(label.uppercase(), style = t.type.label, color = if (enabled) t.colors.text else t.colors.disabled, maxLines = 1)
    }
}

/** A small framed badge ("SMART", "LIVE"). */
@Composable
fun HudBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Box(modifier.drawBehind {
        val b = 1.dp.toPx()
        drawRect(color.copy(alpha = 0.8f), Offset(b / 2, b / 2), Size(size.width - b, size.height - b), style = Stroke(b))
    }.padding(horizontal = 6.dp, vertical = 1.dp)) {
        Text(text, style = t.type.data.copy(fontSize = t.type.data.fontSize * 0.75f), color = color, maxLines = 1)
    }
}

/* Glyphs, drawn into the control's box in its content colour. */

fun DrawScope.glyphPrev(c: Color) {
    val s = minOf(size.width, size.height) * 0.36f
    val cx = size.width / 2
    val cy = size.height / 2
    drawRect(c, Offset(cx - s * 0.62f, cy - s / 2), Size(s * 0.16f, s))
    drawPath(Path().apply { moveTo(cx + s * 0.62f, cy - s / 2); lineTo(cx + s * 0.62f, cy + s / 2); lineTo(cx - s * 0.38f, cy); close() }, c)
}

fun DrawScope.glyphNext(c: Color) {
    val s = minOf(size.width, size.height) * 0.36f
    val cx = size.width / 2
    val cy = size.height / 2
    drawRect(c, Offset(cx + s * 0.46f, cy - s / 2), Size(s * 0.16f, s))
    drawPath(Path().apply { moveTo(cx - s * 0.62f, cy - s / 2); lineTo(cx - s * 0.62f, cy + s / 2); lineTo(cx + s * 0.38f, cy); close() }, c)
}

fun DrawScope.glyphPlay(c: Color) {
    val s = minOf(size.width, size.height) * 0.42f
    val cx = size.width / 2 + s * 0.08f
    val cy = size.height / 2
    drawPath(Path().apply { moveTo(cx - s * 0.45f, cy - s / 2); lineTo(cx + s * 0.5f, cy); lineTo(cx - s * 0.45f, cy + s / 2); close() }, c)
}

fun DrawScope.glyphPause(c: Color) {
    val s = minOf(size.width, size.height) * 0.4f
    val cx = size.width / 2
    val cy = size.height / 2
    val w = s * 0.28f
    drawRect(c, Offset(cx - s * 0.36f, cy - s / 2), Size(w, s))
    drawRect(c, Offset(cx + s * 0.36f - w, cy - s / 2), Size(w, s))
}

fun DrawScope.glyphShuffle(c: Color) {
    val w = size.width * 0.44f
    val h = size.height * 0.32f
    val x0 = (size.width - w) / 2
    val y0 = (size.height - h) / 2
    val st = Stroke(1.8.dp.toPx())
    drawPath(Path().apply { moveTo(x0, y0); lineTo(x0 + w * 0.28f, y0); lineTo(x0 + w * 0.68f, y0 + h); lineTo(x0 + w * 0.9f, y0 + h) }, c, style = st)
    drawPath(Path().apply { moveTo(x0, y0 + h); lineTo(x0 + w * 0.28f, y0 + h); lineTo(x0 + w * 0.4f, y0 + h * 0.72f) }, c, style = st)
    drawPath(Path().apply { moveTo(x0 + w * 0.56f, y0 + h * 0.28f); lineTo(x0 + w * 0.68f, y0); lineTo(x0 + w * 0.9f, y0) }, c, style = st)
    val a = h * 0.36f
    drawPath(Path().apply { moveTo(x0 + w * 0.86f, y0 - a); lineTo(x0 + w + a * 0.3f, y0); lineTo(x0 + w * 0.86f, y0 + a); close() }, c)
    drawPath(Path().apply { moveTo(x0 + w * 0.86f, y0 + h - a); lineTo(x0 + w + a * 0.3f, y0 + h); lineTo(x0 + w * 0.86f, y0 + h + a); close() }, c)
}

fun DrawScope.glyphRepeat(c: Color, one: Boolean) {
    val w = size.width * 0.44f
    val h = size.height * 0.34f
    val x0 = (size.width - w) / 2
    val y0 = (size.height - h) / 2
    val st = Stroke(1.8.dp.toPx())
    drawPath(Path().apply { moveTo(x0, y0 + h * 0.55f); lineTo(x0, y0); lineTo(x0 + w * 0.78f, y0) }, c, style = st)
    drawPath(Path().apply { moveTo(x0 + w, y0 + h * 0.45f); lineTo(x0 + w, y0 + h); lineTo(x0 + w * 0.22f, y0 + h) }, c, style = st)
    val a = h * 0.3f
    drawPath(Path().apply { moveTo(x0 + w * 0.72f, y0 - a); lineTo(x0 + w * 0.98f, y0); lineTo(x0 + w * 0.72f, y0 + a); close() }, c)
    drawPath(Path().apply { moveTo(x0 + w * 0.28f, y0 + h - a); lineTo(x0 + w * 0.02f, y0 + h); lineTo(x0 + w * 0.28f, y0 + h + a); close() }, c)
    if (one) drawRect(c, Offset(size.width / 2 - 1.dp.toPx(), y0 + h * 0.25f), Size(2.dp.toPx(), h * 0.5f))
}

fun DrawScope.glyphDiamond(c: Color, filled: Boolean, bg: Color) {
    val s = minOf(size.width, size.height) * 0.2f
    val cx = size.width / 2
    val cy = size.height / 2
    val outer = Path().apply { moveTo(cx, cy - s); lineTo(cx + s, cy); lineTo(cx, cy + s); lineTo(cx - s, cy); close() }
    if (filled) {
        drawPath(outer, c)
        val i = s * 0.42f
        drawPath(Path().apply { moveTo(cx, cy - i); lineTo(cx + i, cy); lineTo(cx, cy + i); lineTo(cx - i, cy); close() }, bg)
    } else {
        drawPath(outer, c, style = Stroke(1.6.dp.toPx()))
    }
}

fun DrawScope.glyphChevron(c: Color) {
    val h = size.height * 0.4f
    val w = h * 0.6f
    val x = (size.width - w) / 2
    val y = (size.height - h) / 2
    drawPath(Path().apply { moveTo(x, y); lineTo(x + w, y + h / 2); lineTo(x, y + h) }, c, style = Stroke(1.6.dp.toPx()))
}

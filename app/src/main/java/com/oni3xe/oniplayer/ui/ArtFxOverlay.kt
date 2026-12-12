package com.oni3xe.oniplayer.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import com.oni3xe.chromekit.theme.CybrTheme
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.systemReduceMotion

/**
 * Faint scanlines drifting slowly over the album art, with a short glitch every few seconds.
 * The clock is read only inside the draw lambda, so frames redraw without recomposing the screen.
 * [pinnedMs] pins a frame for screenshots.
 */
@Composable
fun Modifier.artFx(pinnedMs: Long?): Modifier {
    val ctx = LocalContext.current
    val scale = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
    val reduce = LocalReduceMotion.current || systemReduceMotion()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val visible = state.isAtLeast(Lifecycle.State.STARTED)
    val motion = ArtFx.motionAllowed(scale, reduce, visible) && pinnedMs == null
    val clock = remember { mutableLongStateOf(pinnedMs ?: 0L) }
    LaunchedEffect(motion, pinnedMs) {
        if (pinnedMs != null) { clock.longValue = pinnedMs; return@LaunchedEffect }
        while (motion) withFrameMillis { clock.longValue = it }
    }
    val red = CybrTheme.tokens.colors.red
    val cyan = CybrTheme.tokens.colors.cyan
    return drawWithContent {
        drawContent()
        clipRect {
            val time = clock.longValue
            var y = 0f
            while (y < size.height) {
                drawRect(Color.Black.copy(alpha = ArtFx.SCANLINE_ALPHA), Offset(0f, y), Size(size.width, 1f))
                y += 3.dp.toPx()
            }
            val g = if (ArtFx.glitchAllowed(scale, reduce, visible) || pinnedMs != null) ArtFx.glitchAt(time) else null
            if (g != null) {
                val progress = ((time - g.startMs).toFloat() / g.durationMs).coerceIn(0f, 1f)
                for (sl in ArtFx.slices(g)) {
                    val h = sl.heightDp.dp.toPx().coerceAtLeast(2f)
                    val top = sl.top * (size.height - h)
                    val dx = sl.dxDp.dp.toPx()
                    val split = sl.splitDp.dp.toPx()
                    // The art slice itself, shifted sideways.
                    clipRect(left = 0f, top = top, right = size.width, bottom = top + h) {
                        translate(left = dx) { this@drawWithContent.drawContent() }
                        // Chromatic split: accent-tinted copies of the same slice, offset either side.
                        // Accent split copies: the art slice itself, shifted a little either side, tinted red / cyan.
                        translate(left = dx - split) {
                            this@drawWithContent.drawContent()
                            drawRect(red.copy(alpha = 0.22f * (1f - progress * 0.5f)), Offset(0f, top), Size(size.width, h), blendMode = BlendMode.Plus)
                        }
                        translate(left = dx + split) {
                            this@drawWithContent.drawContent()
                            drawRect(cyan.copy(alpha = 0.22f * (1f - progress * 0.5f)), Offset(0f, top), Size(size.width, h), blendMode = BlendMode.Plus)
                        }
                    }
                    drawLine(cyan.copy(alpha = 0.35f), Offset(0f, top), Offset(size.width, top), 1f)
                }
                // Quick tear flicker at the start of the glitch.
                if (progress < 0.25f) drawRect(cyan.copy(alpha = 0.05f))
            }
        }
    }
}

/** Pinned art-FX frame for screenshots; null animates. */
val LocalArtFxFrame = androidx.compose.runtime.staticCompositionLocalOf<Long?> { null }

package com.oni3xe.oniplayer.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import android.os.SystemClock
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Modifier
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
 * Faint scanlines over the album art, with a short glitch every few seconds.
 * The scanlines are static (plain rects, one pixel high, as before). Only a glitch needs frames: a scheduler sleeps until the
 * next one, drives frames for its ~100 ms and sleeps again, so the art is not redrawn 60 times a second for nothing.
 * The clock and the active glitch are read only inside the draw lambda. [pinnedMs] pins a frame for screenshots.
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
    val paneActive = LocalPaneActive.current
    // Milliseconds on the glitch schedule, and the glitch running now (null between glitches).
    val clock = remember { mutableLongStateOf(pinnedMs ?: 0L) }
    val active = remember { mutableStateOf(pinnedMs?.let { ArtFx.glitchAt(it) }) }
    LaunchedEffect(motion, pinnedMs) {
        if (pinnedMs != null) { clock.longValue = pinnedMs; active.value = ArtFx.glitchAt(pinnedMs); return@LaunchedEffect }
        active.value = null
        if (!motion) return@LaunchedEffect
        // The schedule runs only while the pane overlaps the pager's viewport (read here, in the effect, so a pane sliding
        // in or out is not recomposed); coming back starts a fresh schedule, so nothing catches up on the time spent away.
        snapshotFlow { paneActive.value }.collectLatest { on ->
            active.value = null
            if (!on) return@collectLatest
            val origin = SystemClock.uptimeMillis()
            var i = 0
            var t = 0L
            while (true) {
                val start = t + ArtFx.gapMs(i)
                val g = ArtFx.glitch(i, start)
                val wait = origin + start - SystemClock.uptimeMillis()
                if (wait > 0) delay(wait)
                clock.longValue = start
                active.value = g
                do {
                    withFrameMillis { clock.longValue = start + (SystemClock.uptimeMillis() - (origin + start)) }
                } while (clock.longValue < start + g.durationMs)
                active.value = null
                t = start + g.durationMs
                i++
            }
        }
    }
    val red = CybrTheme.tokens.colors.red
    val cyan = CybrTheme.tokens.colors.cyan
    return drawWithCache {
        val step = 3.dp.toPx()
        val scan = Color.Black.copy(alpha = ArtFx.SCANLINE_ALPHA)
        onDrawWithContent {
            drawContent()
            clipRect {
                var y = 0f
                while (y < size.height) { drawRect(scan, Offset(0f, y), Size(size.width, 1f)); y += step }
                val g = active.value
                if (g != null) {
                    val time = clock.longValue
                    val progress = ((time - g.startMs).toFloat() / g.durationMs).coerceIn(0f, 1f)
                    for (sl in ArtFx.slices(g)) {
                        val h = sl.heightDp.dp.toPx().coerceAtLeast(2f)
                        val top = sl.top * (size.height - h)
                        val dx = sl.dxDp.dp.toPx()
                        val split = sl.splitDp.dp.toPx()
                        // The art slice itself, shifted sideways.
                        clipRect(left = 0f, top = top, right = size.width, bottom = top + h) {
                            translate(left = dx) { this@onDrawWithContent.drawContent() }
                            // Chromatic split: accent-tinted copies of the same slice, offset either side.
                            translate(left = dx - split) {
                                this@onDrawWithContent.drawContent()
                                drawRect(red.copy(alpha = 0.22f * (1f - progress * 0.5f)), Offset(0f, top), Size(size.width, h), blendMode = BlendMode.Plus)
                            }
                            translate(left = dx + split) {
                                this@onDrawWithContent.drawContent()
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
}

/** Pinned art-FX frame for screenshots; null animates. */
val LocalArtFxFrame = androidx.compose.runtime.staticCompositionLocalOf<Long?> { null }

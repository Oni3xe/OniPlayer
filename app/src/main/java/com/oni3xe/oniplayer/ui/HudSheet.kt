package com.oni3xe.oniplayer.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.theme.CybrTheme

/**
 * Shared app-side chrome for HUD sheets, menus and dialogs: a near-opaque panel (94% of the surface
 * colour). The content behind is blurred on API 31+ ([hudBackdrop]) and dimmed with a scrim below.
 * ChromeKit follow-up: fold this into the kit's hudPanel, which still fills with the 85% scrim.
 */
const val HUD_PANEL_ALPHA = 0.94f

/** Counts open sheets, menus and dialogs, so the background layer blurs or dims while any is open. */
class HudOverlayState {
    var count by mutableIntStateOf(0)
    val open: Boolean get() = count > 0
}

val LocalHudOverlay = staticCompositionLocalOf { HudOverlayState() }

/** Marks an overlay as open while [open] is true and this is composed. */
@Composable
fun HudOverlayEffect(open: Boolean = true) {
    val state = LocalHudOverlay.current
    DisposableEffect(state, open) {
        if (open) state.count++
        onDispose { if (open) state.count-- }
    }
}

@Composable
fun hudPanelColor(): Color = CybrTheme.tokens.colors.surface1.copy(alpha = HUD_PANEL_ALPHA)

fun hudBlurSupported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.S

/** Goes after the kit's hudPanel(): paints the near-opaque fill over the kit scrim, inside the 1dp frame. */
@Composable
fun Modifier.hudSolidPanel(inset: Dp = 1.5.dp): Modifier {
    val c = hudPanelColor()
    return drawWithContent {
        val i = inset.toPx()
        drawRect(c, Offset(i, i), Size((size.width - 2 * i).coerceAtLeast(0f), (size.height - 2 * i).coerceAtLeast(0f)))
        drawContent()
    }
}

/** Applied to the background layer: blur on API 31+, dim scrim on older versions, nothing when no overlay is open. */
fun Modifier.hudBackdrop(open: Boolean, blur: Boolean = hudBlurSupported()): Modifier = when {
    !open -> this
    blur -> blur(14.dp, BlurredEdgeTreatment.Rectangle)
    else -> drawWithContent {
        drawContent()
        drawRect(Color.Black.copy(alpha = 0.55f))
    }
}

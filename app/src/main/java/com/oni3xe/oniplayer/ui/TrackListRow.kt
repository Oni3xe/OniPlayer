package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.PressPhase
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.CybrTheme

/** URIs of the favourite tracks; provided once at the root so every track row recolours live when a song is (un)favourited. */
val LocalFavourites = staticCompositionLocalOf<Set<String>> { emptySet() }

/**
 * Title colour of a track row. The now-playing / selected highlight wins (cyan, as the row's own highlight),
 * otherwise a favourite uses the theme accent (the primary accent, red in every theme's tokens), else body text.
 */
@Composable
fun trackTitleColor(favourite: Boolean, highlight: Boolean): Color {
    val c = CybrTheme.tokens.colors
    return when {
        highlight -> c.cyan
        favourite -> c.red
        else -> c.text
    }
}

/**
 * The shared track row, drawn like ChromeKit's HudListRow (same sizes, fills, press and highlight bar) but with a
 * title colour of its own, so favourites can take the accent. Used for library, playlist and queue track rows.
 */
@Composable
fun TrackListRow(
    title: String,
    subtitle: String?,
    favourite: Boolean,
    highlight: Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val t = CybrTheme.tokens
    val press = rememberHudPress()
    val fill = when {
        press.phase == PressPhase.Pressed -> t.colors.redDeep
        highlight -> t.colors.cyanDeep
        else -> Color.Transparent
    }
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = Tokens.Layout.LIST_ROW_MIN_HEIGHT_DP.dp)
            .hudPress(press, true, Role.Button, onClick = onClick, onLongClick = onLongClick)
            .background(fill)
            .then(if (highlight && leading != null) Modifier.drawBehind { drawRect(t.colors.cyan, size = Size(Tokens.Space.S4.dp.toPx(), size.height)) } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (highlight && leading == null) Box(Modifier.width(Tokens.Space.S4.dp).fillMaxHeight().background(t.colors.cyan))
        Row(
            Modifier.weight(1f).padding(horizontal = Tokens.Space.GUTTER.dp, vertical = Tokens.Space.S8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) Box(Modifier.padding(end = Tokens.Space.S12.dp)) { leading() }
            Column(Modifier.weight(1f)) {
                Text(title, style = t.type.body, color = trackTitleColor(favourite, highlight), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, style = t.type.data, color = t.colors.textMuted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) {
                Row(
                    Modifier.padding(start = Tokens.Space.S12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S8.dp),
                    content = trailing,
                )
            }
        }
    }
}

/** Sharp square placeholder for a track without art: 1dp frame and a small level-meter glyph. */
@Composable
fun TrackArtPlaceholder(modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Box(
        modifier.background(t.colors.surface2).drawBehind {
            val b = 1.dp.toPx()
            drawRect(t.colors.redDim, Offset(b / 2, b / 2), Size(size.width - b, b))
            drawRect(t.colors.redDim, Offset(b / 2, size.height - b - b / 2 + b / 2), Size(size.width - b, b))
            drawRect(t.colors.redDim, Offset(b / 2, b / 2), Size(b, size.height - b))
            drawRect(t.colors.redDim, Offset(size.width - b - b / 2 + b / 2, b / 2), Size(b, size.height - b))

            val w = size.width
            val h = size.height
            val bars = 4
            val bw = w * 0.09f
            val gap = w * 0.07f
            val total = bars * bw + (bars - 1) * gap
            val heights = floatArrayOf(0.35f, 0.6f, 0.45f, 0.25f)
            for (i in 0 until bars) {
                val bh = h * heights[i]
                drawRect(t.colors.redDim, Offset((w - total) / 2 + i * (bw + gap), (h + h * 0.6f) / 2 - bh), Size(bw, bh))
            }
        },
    )
}

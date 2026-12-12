package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudWindowButton
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Track

/** Row height of every list row: the kit's list-row minimum (64dp). */
val ROW_HEIGHT: Dp = Tokens.Layout.LIST_ROW_MIN_HEIGHT_DP.dp

/** One list slot when dragging: the row plus the 1dp separator `HudList` draws under it. */
private val ROW_PITCH: Dp = ROW_HEIGHT + 1.dp

fun formatTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Text("// ${text.uppercase()}", style = t.type.label, color = t.colors.textMuted, modifier = modifier.padding(vertical = t.spacing.s))
}

/**
 * A list row: the kit's `HudListRow` with album art as `leading`, [meta] (duration, `>`) and
 * [trailing] as trailing slots, [highlight] as `selected`, and [onLongClick] (add to playlist).
 * Subtitles use the kit ellipsis (`subtitleEllipsis = true`). Always placed in a `HudList`.
 */
@Composable
fun OniRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    artUri: String? = null,
    showArt: Boolean = false,
    meta: String? = null,
    highlight: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    /** Set for a song row: its title takes the accent colour when the song is a favourite. */
    trackUri: String? = null,
    /** Sharp square thumbnail with the sharp no-art placeholder (playlist rows). */
    squareArt: Boolean = false,
    onClick: () -> Unit,
) {
    val t = CybrTheme.tokens
    val leading: (@Composable () -> Unit)? = if (showArt) ({ AlbumArt(artUri, Modifier.size(if (squareArt) 44.dp else 40.dp), maxPx = 96, square = squareArt) }) else null
    if (trackUri != null) {
        val fav = trackUri in LocalFavourites.current
        val endT: (@Composable RowScope.() -> Unit)? = if (meta != null || trailing != null) {
            {
                if (meta != null) Text(meta, style = t.type.data, color = t.colors.cyan, maxLines = 1, softWrap = false)
                trailing?.invoke(this)
            }
        } else null
        TrackListRow(title, subtitle, fav, highlight, modifier, leading, endT, onLongClick, onClick)
        return
    }
    val end: (@Composable RowScope.() -> Unit)? = if (meta != null || trailing != null) {
        {
            if (meta != null) Text(meta, style = t.type.data, color = t.colors.cyan, maxLines = 1, softWrap = false)
            trailing?.invoke(this)
        }
    } else null
    HudListRow(
        title,
        modifier,
        subtitle,
        selected = highlight,
        leading = leading,
        subtitleEllipsis = true,
        trailing = end,
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

@Composable
fun TrackRow(track: Track, onClick: () -> Unit, onLongClick: () -> Unit, showArt: Boolean = true, number: Boolean = false, highlight: Boolean = false) {
    val prefix = if (number && track.trackNo > 0) "%02d  ".format(track.trackNo) else ""
    OniRow(
        title = prefix + track.title,
        subtitle = "${track.artist}  /  ${track.album}",
        artUri = track.uri,
        showArt = showArt,
        trackUri = track.uri,
        meta = if (track.durationMs > 0) formatTime(track.durationMs) else null,
        highlight = highlight,
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

/** Small in-row command (remove, etc.): an in-window button, so it follows the launcher style. */
@Composable
fun GlyphButton(glyph: String, description: String, onClick: () -> Unit) {
    HudWindowButton(glyph, contentDescription = description, onClick = onClick)
}

/**
 * Drag-to-reorder handle for a fixed-height row: dragging past half a row moves the item one slot.
 * Apply [DragState.rowModifier] to the row so it follows the finger.
 */
class DragState {
    var offset by mutableFloatStateOf(0f)
    val rowModifier: Modifier get() = Modifier.graphicsLayer { translationY = offset }
}

@Composable
fun DragHandle(index: Int, count: Int, state: DragState, onMove: (Int, Int) -> Unit) {
    val t = CybrTheme.tokens
    val rowPx = with(LocalDensity.current) { ROW_PITCH.toPx() }
    val idx by rememberUpdatedState(index)
    val n by rememberUpdatedState(count)
    val move by rememberUpdatedState(onMove)
    Box(
        Modifier
            .size(Tokens.Layout.BUTTON_TOUCH_HEIGHT_DP.dp)
            .semantics { contentDescription = "Drag to reorder" }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { state.offset = 0f },
                    onDragCancel = { state.offset = 0f },
                ) { change, dy ->
                    change.consume()
                    state.offset += dy
                    if (state.offset > rowPx / 2 && idx < n - 1) {
                        move(idx, idx + 1); state.offset -= rowPx
                    } else if (state.offset < -rowPx / 2 && idx > 0) {
                        move(idx, idx - 1); state.offset += rowPx
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("::", style = t.type.data, color = t.colors.cyan)
    }
}

/** Square-thumb HUD slider (seek bar, EQ bands). Tap or drag; [onCommit] fires on release. */
@Composable
fun HudSlider(
    fraction: Float,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDrag: ((Float) -> Unit)? = null,
    description: String = "Slider",
) {
    val t = CybrTheme.tokens
    var dragging by remember { mutableStateOf<Float?>(null) }
    val commit by rememberUpdatedState(onCommit)
    val preview by rememberUpdatedState(onDrag)
    val shown = (dragging ?: fraction).coerceIn(0f, 1f)
    Box(
        modifier
            .height(32.dp)
            .semantics { contentDescription = description }
            .pointerInput(Unit) { detectTapGestures { commit((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { dragging?.let(commit); dragging = null },
                    onDragCancel = { dragging = null },
                ) { change, _ ->
                    change.consume()
                    dragging = (change.position.x / size.width).coerceIn(0f, 1f).also { f -> preview?.invoke(f) }
                }
            }
            .drawBehind {
                val track = 4.dp.toPx()
                val y = (size.height - track) / 2
                drawRect(t.colors.redDeep, Offset(0f, y), Size(size.width, track))
                drawRect(t.colors.red, Offset(0f, y), Size(size.width * shown, track))
                val thumb = 12.dp.toPx()
                val x = (size.width * shown - thumb / 2).coerceIn(0f, size.width - thumb)
                drawRect(t.colors.cyan, Offset(x, (size.height - thumb) / 2), Size(thumb, thumb))
            },
    )
}

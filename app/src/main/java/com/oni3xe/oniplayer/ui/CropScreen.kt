package com.oni3xe.oniplayer.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.PlaylistImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Square crop for a playlist image: pan and pinch to zoom under a fixed square frame. */
@Composable
fun CropCoverScreen(playlistId: Long, uri: String, a: OniActions) {
    val t = CybrTheme.tokens
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { PlaylistImages.decode(context, Uri.parse(uri))?.asImageBitmap() }.getOrNull() }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var frame by remember { mutableFloatStateOf(0f) }
    var viewW by remember { mutableFloatStateOf(0f) }
    var viewH by remember { mutableFloatStateOf(0f) }
    Page("Crop image", dock = { BackDock(a) }) {
        Column(Modifier.fillMaxSize().padding(t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Text("// CROP TO SQUARE  //  DRAG TO MOVE, PINCH TO ZOOM", style = t.type.data, color = t.colors.cyanDim)
            val img = image
            Box(
                Modifier.fillMaxWidth().weight(1f).pointerInput(img) {
                    detectTransformGestures { _, drag, gestureZoom, _ ->
                        zoom = (zoom * gestureZoom).coerceIn(1f, 6f)
                        pan += drag.x
                        panY += drag.y
                    }
                },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    viewW = size.width
                    viewH = size.height
                    val side = minOf(size.width, size.height) * 0.92f
                    frame = side
                    drawRect(Color.Black)
                    if (img != null) {
                        // base scale: the image covers the square frame
                        val base = side / minOf(img.width, img.height)
                        val scale = base * zoom
                        val dw = img.width * scale
                        val dh = img.height * scale
                        val maxX = max(0f, (dw - side) / 2)
                        val maxY = max(0f, (dh - side) / 2)
                        pan = pan.coerceIn(-maxX, maxX)
                        panY = panY.coerceIn(-maxY, maxY)
                        val cx = size.width / 2 + pan
                        val cy = size.height / 2 + panY
                        val fl = (size.width - side) / 2
                        val ft = (size.height - side) / 2
                        drawImage(
                            img, dstOffset = IntOffset((cx - dw / 2).roundToInt(), (cy - dh / 2).roundToInt()),
                            dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                        )
                        // dim outside the frame
                        val dim = Color.Black.copy(alpha = 0.62f)
                        drawRect(dim, Offset(0f, 0f), Size(size.width, ft))
                        drawRect(dim, Offset(0f, ft + side), Size(size.width, size.height - ft - side))
                        drawRect(dim, Offset(0f, ft), Size(fl, side))
                        drawRect(dim, Offset(fl + side, ft), Size(size.width - fl - side, side))
                        drawRect(t.colors.cyan, Offset(fl, ft), Size(side, side), style = Stroke(2.dp.toPx()))
                        val k = 18.dp.toPx()
                        listOf(Offset(fl, ft) to Offset(1f, 1f), Offset(fl + side, ft) to Offset(-1f, 1f), Offset(fl, ft + side) to Offset(1f, -1f), Offset(fl + side, ft + side) to Offset(-1f, -1f)).forEach { (c, d) ->
                            drawLine(t.colors.red, c, Offset(c.x + d.x * k, c.y), 3.dp.toPx())
                            drawLine(t.colors.red, c, Offset(c.x, c.y + d.y * k), 3.dp.toPx())
                        }
                    }
                }
            }
            if (img == null) Text("LOADING IMAGE...", style = t.type.data, color = t.colors.textMuted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                CutButton("Back", Modifier.weight(1f), fillCell = true, onClick = a::cancelCrop)
                CutButton("Use image", Modifier.weight(1f), fillCell = true, filled = true, enabled = img != null, contentDescription = "Save cropped playlist image") {
                    val i = img ?: return@CutButton
                    val side = frame
                    val base = side / minOf(i.width, i.height)
                    val scale = base * zoom
                    val dw = i.width * scale
                    val dh = i.height * scale
                    val cx = viewW / 2 + pan
                    val cy = viewH / 2 + panY
                    val fl = (viewW - side) / 2
                    val ft = (viewH - side) / 2
                    val left = (fl - (cx - dw / 2)) / scale
                    val top = (ft - (cy - dh / 2)) / scale
                    a.savePlaylistImage(playlistId, uri, left, top, side / scale)
                }
            }
        }
    }
}

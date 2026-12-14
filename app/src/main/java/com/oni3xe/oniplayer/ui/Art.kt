package com.oni3xe.oniplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.theme.CybrTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Embedded album art only (no folder images, no network), decoded small and cached. */
object ArtCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    // One ImageBitmap per cached bitmap: a row that comes back on screen reuses it instead of wrapping the bitmap again.
    private val images = HashMap<Bitmap, ImageBitmap>()

    @Synchronized
    private fun image(bmp: Bitmap): ImageBitmap = images.getOrPut(bmp) { bmp.asImageBitmap() }

    @Synchronized
    private fun forgetImages() {
        val live = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Bitmap, Boolean>())
        live.addAll(cache.snapshot().values)
        images.keys.retainAll(live)
    }

    /** The shared image for a bitmap returned by [load]. */
    fun wrap(bmp: Bitmap): ImageBitmap = image(bmp)

    /** True when [uri] was read before and has no embedded picture: the placeholder is final, no thread hop needed. */
    fun isMissing(uri: String): Boolean = uri in missing

    /** Bumped on every [invalidate] so on-screen art reloads. */
    val generation = androidx.compose.runtime.mutableIntStateOf(0)

    /** Drops every cached size of [uri] (after a tag write changed its picture). */
    fun invalidate(uri: String) {
        generation.intValue++
        missing.remove(uri)
        cache.snapshot().keys.filter { it.startsWith("$uri@") }.forEach { cache.remove(it) }
        forgetImages()
    }

    /**
     * Art decodes run here: a few at a time, so a fast scroll through a long list cannot start dozens of metadata
     * reads at once and fight the player and the UI for the CPU and the storage provider.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val decoder = Dispatchers.IO.limitedParallelism(3)

    /** Thumbnails queue on [decoder]; the big art (Now Playing, one at a time) never waits behind a row's decode. */
    fun dispatcherFor(maxPx: Int) = if (maxPx <= THUMB_MAX_PX) decoder else Dispatchers.IO
    const val THUMB_MAX_PX = 256

    /** The cached bitmap for [uri] at [maxPx], or null: lets a row draw its art on the first frame instead of after a thread hop. */
    fun peek(uri: String, maxPx: Int): Bitmap? = cache.get("$uri@$maxPx")

    /** The cached art for [uri] at [maxPx] as an image, or null. */
    fun peekImage(uri: String, maxPx: Int): ImageBitmap? = peek(uri, maxPx)?.let { image(it) }

    fun load(context: Context, uri: String, maxPx: Int): Bitmap? {
        val key = "$uri@$maxPx"
        cache.get(key)?.let { return it }
        if (uri in missing) return null
        val r = MediaMetadataRetriever()
        val bytes = try {
            r.setDataSource(context, Uri.parse(uri))
            r.embeddedPicture
        } catch (_: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
        if (bytes == null) {
            missing += uri
            return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        if (bmp == null) missing += uri else cache.put(key, bmp)
        return bmp
    }
}

/** Album art square: the embedded picture, or the chromekit placeholder. */
@Composable
fun AlbumArt(uri: String?, modifier: Modifier = Modifier, maxPx: Int = 256, square: Boolean = false) {
    val context = LocalContext.current
    val gen = ArtCache.generation.intValue
    val cached = remember(uri, maxPx, gen) { uri?.let { ArtCache.peekImage(it, maxPx) } }
    // Cached art (or a track already known to have none) is final on the first frame: no loader coroutine and no
    // second composition when the row comes back on screen, as every row does when its tab is reopened.
    val settled = uri == null || cached != null || remember(uri, gen) { uri != null && ArtCache.isMissing(uri) }
    val loaded = if (settled) null else {
        val art by produceState<ImageBitmap?>(null, uri, maxPx, gen) {
            value = withContext(ArtCache.dispatcherFor(maxPx)) {
                runCatching { ArtCache.load(context, uri!!, maxPx)?.let { ArtCache.wrap(it) } }.getOrNull()
            }
        }
        art
    }
    val t = CybrTheme.tokens
    val shape = t.shapes.chamfer
    val image = cached ?: loaded
    if (image != null) {
        Image(image, contentDescription = "Album art", contentScale = ContentScale.Crop, modifier = if (square) modifier else modifier.clip(shape))
    } else if (square) {
        TrackArtPlaceholder(modifier)
    } else {
        ArtPlaceholder(modifier)
    }
}

/** Placeholder: chamfered panel, a level-meter glyph and the `//ND` mark. Colours from tokens only. */
@Composable
fun ArtPlaceholder(modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    val shape = t.shapes.chamfer
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(t.colors.surface2, shape)
            .border(Tokens.Shape.BORDER_DP.dp, t.colors.redDim, shape),
    ) {
        val big = maxWidth > 96.dp
        Box(
            Modifier.fillMaxSize().drawBehind {
                val bars = floatArrayOf(0.35f, 0.7f, 0.5f, 0.9f, 0.6f, 0.3f, 0.55f)
                val pad = size.width * 0.18f
                val w = (size.width - 2 * pad) / (bars.size * 2 - 1)
                val base = size.height * 0.72f
                val span = size.height * 0.42f
                bars.forEachIndexed { i, h ->
                    drawRect(t.colors.redDeep, Offset(pad + i * 2 * w, base - span), Size(w, span))
                    drawRect(if (i == 3) t.colors.cyan else t.colors.red, Offset(pad + i * 2 * w, base - span * h), Size(w, span * h))
                }
                drawRect(t.colors.redDim, Offset(pad, base + w * 0.6f), Size(size.width - 2 * pad, Tokens.Shape.BORDER_DP.dp.toPx()))
            },
        )
        if (big) {
            Text("//ND", style = t.type.data, color = t.colors.textMuted, modifier = Modifier.align(Alignment.BottomEnd).padding(t.spacing.m))
        }
    }
}

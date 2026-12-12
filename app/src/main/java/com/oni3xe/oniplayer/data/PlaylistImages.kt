package com.oni3xe.oniplayer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File

/** Playlist images: decode the picked picture small, crop a square, save a downscaled JPEG in app-private storage. */
object PlaylistImages {
    const val OUT_PX = 1024
    private const val DECODE_MAX = 2048

    fun dir(context: Context): File = File(context.filesDir, "covers").apply { mkdirs() }

    /** Decodes [uri] with the long side at most ~[DECODE_MAX] px. */
    fun decode(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DECODE_MAX) sample *= 2
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    /** Crops the square ([left], [top], [size]) in the decoded image's pixels and writes covers/playlist-<id>-<time>.jpg. */
    fun saveCrop(context: Context, id: Long, uri: Uri, left: Float, top: Float, size: Float): String? {
        val src = decode(context, uri) ?: return null
        val side = size.toInt().coerceIn(1, minOf(src.width, src.height))
        val x = left.toInt().coerceIn(0, src.width - side)
        val y = top.toInt().coerceIn(0, src.height - side)
        var square = Bitmap.createBitmap(src, x, y, side, side)
        if (side > OUT_PX) square = Bitmap.createScaledBitmap(square, OUT_PX, OUT_PX, true)
        val file = File(dir(context), "playlist-" + id + "-" + System.currentTimeMillis() + ".jpg")
        file.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return file.path
    }

    /** Deletes every stored image of playlist [id] (custom crops and the legacy covers/<id> file). */
    fun deleteFor(context: Context, id: Long, coverPath: String?) {
        if (!coverPath.isNullOrEmpty()) File(coverPath).delete()
        File(dir(context), id.toString()).delete()
        dir(context).listFiles()?.filter { it.name.startsWith("playlist-" + id + "-") }?.forEach { it.delete() }
    }
}

package com.oni3xe.oniplayer.export

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.oni3xe.oniplayer.data.Track
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

fun Track.identity(): TrackIdentity = TrackIdentity()

/**
 * Reads recording identifiers and audio quality from metadata headers without copying whole audio files.
 * Results are cached by URI, size and modification time in the app's cache directory.
 */
class TrackIdentityReader(private val context: Context) {
    private val cacheFile = File(context.cacheDir, "playlist-identities.json")
    private val memory = HashMap<String, TrackIdentity>()
    private var dirty = false

    init {
        runCatching {
            if (cacheFile.isFile) {
                val o = JSONObject(cacheFile.readText())
                for (k in o.keys()) {
                    val v = o.getJSONObject(k)
                    val a = v.optJSONArray("mb") ?: JSONArray()
                    memory[k] = TrackIdentity(
                        mbids = List(a.length()) { a.getString(it) },
                        isrc = v.optString("isrc", ""),
                        bitDepth = v.optInt("bits"),
                        sampleRate = v.optInt("rate"),
                        bitrate = v.optInt("bitrate"),
                        lossless = if (v.has("lossless")) v.getBoolean("lossless") else null,
                    )
                }
            }
        }
    }

    @Synchronized
    fun read(t: Track): TrackIdentity {
        val key = t.uri + "|" + t.size + "|" + t.modified
        memory[key]?.let { return it }
        var success = false
        var result = TrackIdentity()
        runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(t.uri), "r")?.use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).use { input ->
                    result = AudioIdentityParser.parse(input.channel)
                    success = true
                }
            }
        }
        if (result.sampleRate == 0 || result.bitrate == 0) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(t.uri))
                fun n(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
                result = result.copy(
                    bitrate = if (result.bitrate > 0) result.bitrate else n(MediaMetadataRetriever.METADATA_KEY_BITRATE),
                    sampleRate = if (result.sampleRate > 0) result.sampleRate else if (Build.VERSION.SDK_INT >= 31) n(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE) else 0,
                    bitDepth = if (result.bitDepth > 0) result.bitDepth else if (Build.VERSION.SDK_INT >= 31) n(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE) else 0,
                )
            } catch (_: Exception) {
                // Missing quality information falls back to the file format and estimated bitrate.
            } finally {
                runCatching { r.release() }
            }
        }
        if (success) {
            memory[key] = result
            dirty = true
        }
        return result
    }

    @Synchronized
    fun save() {
        if (!dirty) return
        runCatching {
            val o = JSONObject()
            // Keep the cache bounded.
            memory.entries.toList().takeLast(10_000).forEach { (k, v) ->
                val j = JSONObject()
                    .put("mb", JSONArray(v.mbids))
                    .put("isrc", v.isrc)
                    .put("bits", v.bitDepth)
                    .put("rate", v.sampleRate)
                    .put("bitrate", v.bitrate)
                v.lossless?.let { j.put("lossless", it) }
                o.put(k, j)
            }
            val tmp = File(cacheFile.path + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeText(o.toString())
                tmp.delete()
            }
            dirty = false
        }
    }

    companion object {
        @Volatile private var instance: TrackIdentityReader? = null
        fun get(context: Context): TrackIdentityReader =
            instance ?: synchronized(this) {
                instance ?: TrackIdentityReader(context.applicationContext).also { instance = it }
            }
    }
}

/** Positional parser for FLAC, ID3, MP4, WAV, AIFF and Ogg metadata. */
object AudioIdentityParser {
    private const val LIMIT = 16 * 1024 * 1024

    private class Acc {
        val mb = LinkedHashSet<String>()
        var isrc = ""
        var bits = 0
        var rate = 0
        var bitrate = 0
        var lossless: Boolean? = null

        fun tag(key: String, value: String) {
            val v = value.trim().trim('\u0000').trim()
            if (v.isEmpty()) return
            when (key.trim().lowercase(Locale.ROOT)) {
                "musicbrainz_trackid", "musicbrainz track id", "musicbrainz trackid",
                "musicbrainz_recordingid", "musicbrainz recording id", "musicbrainz_recording_id" ->
                    v.split('\u0000', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { mb += it }
                "isrc", "tsrc" -> if (isrc.isEmpty()) isrc = v.split('\u0000').first().replace("-", "").uppercase(Locale.ROOT)
            }
        }

        fun result() = TrackIdentity(mb.toList(), isrc, bits, rate, bitrate, lossless)
    }

    private class Src(val ch: FileChannel) {
        val size = ch.size()
        fun read(pos: Long, count: Int): ByteArray {
            if (pos < 0 || count < 0 || count > LIMIT || pos + count > size) return ByteArray(0)
            val b = ByteBuffer.allocate(count)
            var p = pos
            while (b.hasRemaining()) {
                val n = ch.read(b, p)
                if (n <= 0) break
                p += n
            }
            return if (b.position() == count) b.array() else b.array().copyOf(b.position())
        }
    }

    private fun u8(b: ByteArray, i: Int) = if (i in b.indices) b[i].toInt() and 255 else 0
    private fun be(b: ByteArray, i: Int, n: Int): Long {
        var v = 0L
        for (k in 0 until n) v = (v shl 8) or u8(b, i + k).toLong()
        return v
    }
    private fun le(b: ByteArray, i: Int, n: Int): Long {
        var v = 0L
        for (k in n - 1 downTo 0) v = (v shl 8) or u8(b, i + k).toLong()
        return v
    }
    private fun str(b: ByteArray, i: Int = 0, n: Int = b.size - i): String =
        if (i < 0 || n < 0 || i + n > b.size) "" else String(b, i, n, Charsets.ISO_8859_1)
    private fun syncsafe(b: ByteArray, i: Int): Int =
        (u8(b, i) shl 21) or (u8(b, i + 1) shl 14) or (u8(b, i + 2) shl 7) or u8(b, i + 3)

    fun parse(ch: FileChannel): TrackIdentity {
        val a = Acc()
        val s = Src(ch)
        try {
            var start = 0L
            val head = s.read(0, 12)
            if (str(head, 0, 3) == "ID3") {
                start = id3(s, 0, a)
            }
            val h = s.read(start, minOf(12L, (s.size - start).coerceAtLeast(0)).toInt())
            when {
                str(h, 0, minOf(4, h.size)) == "fLaC" -> flac(s, start + 4, a)
                str(h, 0, minOf(4, h.size)) == "RIFF" -> riff(s, a, wav = true)
                str(h, 0, minOf(4, h.size)) == "FORM" -> riff(s, a, wav = false)
                str(h, 0, minOf(4, h.size)) == "OggS" -> ogg(s, a)
                h.size >= 8 && str(h, 4, 4) == "ftyp" -> {
                    a.lossless = false
                    mp4(s, 0, s.size, a, 0)
                }
                else -> Unit
            }
            // Trailing ID3 (some MP3 alternatives) is not needed when the leading tag was read.
        } catch (_: Exception) {
            // Return whatever valid metadata was read from a truncated or unusual file.
        }
        return a.result()
    }

    private fun flac(s: Src, start: Long, a: Acc) {
        a.lossless = true
        var p = start
        var blocks = 0
        while (p + 4 <= s.size && blocks++ < 256) {
            val h = s.read(p, 4)
            if (h.size < 4) break
            val type = u8(h, 0) and 127
            val len = be(h, 1, 3).toInt()
            if (type == 0 && len >= 18) {
                val b = s.read(p + 4, 18)
                if (b.size == 18) {
                    val v = be(b, 10, 8)
                    a.rate = ((v ushr 44) and 0xfffff).toInt()
                    a.bits = (((v ushr 36) and 31) + 1).toInt()
                }
            } else if (type == 4) {
                vorbis(s.read(p + 4, len), 0, a)
            }
            p += 4L + len
            if (u8(h, 0) and 128 != 0) break
        }
    }

    private fun vorbis(b: ByteArray, start: Int, a: Acc) {
        var p = start
        if (p + 4 > b.size) return
        val vendor = le(b, p, 4).toInt()
        p += 4
        if (vendor < 0 || p.toLong() + vendor + 4 > b.size) return
        p += vendor
        val count = le(b, p, 4).toInt()
        p += 4
        for (i in 0 until count.coerceIn(0, 100_000)) {
            if (p + 4 > b.size) return
            val n = le(b, p, 4).toInt()
            p += 4
            if (n < 0 || p.toLong() + n > b.size) return
            val c = String(b, p, n, Charsets.UTF_8)
            val eq = c.indexOf('=')
            if (eq > 0) a.tag(c.substring(0, eq), c.substring(eq + 1))
            p += n
        }
    }

    private fun id3(s: Src, pos: Long, a: Acc): Long {
        val h = s.read(pos, 10)
        if (h.size < 10 || str(h, 0, 3) != "ID3") return pos
        val ver = u8(h, 3)
        val flags = u8(h, 5)
        val len = syncsafe(h, 6)
        val end = pos + 10L + len + if (ver == 4 && flags and 0x10 != 0) 10 else 0
        if (ver !in 2..4) return end
        val body = s.read(pos + 10, len)
        var p = 0
        if (flags and 0x40 != 0 && ver >= 3 && body.size >= 4) {
            p = if (ver == 4) syncsafe(body, 0) else be(body, 0, 4).toInt() + 4
        }
        val hs = if (ver == 2) 6 else 10
        while (p >= 0 && p + hs <= body.size) {
            val idLen = if (ver == 2) 3 else 4
            val id = str(body, p, idLen)
            if (id.isEmpty() || id[0] == '\u0000') break
            val n = when (ver) {
                2 -> be(body, p + 3, 3).toInt()
                3 -> be(body, p + 4, 4).toInt()
                else -> syncsafe(body, p + 4)
            }
            p += hs
            if (n <= 0 || p.toLong() + n > body.size) break
            val f = body.copyOfRange(p, p + n)
            p += n
            when (id) {
                "TSRC", "TRC" -> {
                    val parts = splitText(f, 1, u8(f, 0))
                    a.tag("ISRC", parts.first)
                }
                "TXXX", "TXX" -> {
                    val enc = u8(f, 0)
                    val parts = splitText(f, 1, enc)
                    if (parts.second < f.size) a.tag(parts.first, splitText(f, parts.second, enc).first)
                }
                "UFID", "UFI" -> {
                    val z = f.indexOf(0)
                    if (z >= 0 && str(f, 0, z).contains("musicbrainz", ignoreCase = true)) {
                        a.tag("MUSICBRAINZ_TRACKID", String(f, z + 1, f.size - z - 1, Charsets.UTF_8))
                    }
                }
            }
        }
        return end
    }

    private fun splitText(f: ByteArray, start: Int, enc: Int): Pair<String, Int> {
        if (start >= f.size) return "" to f.size
        val wide = enc == 1 || enc == 2
        var end = start
        if (wide) {
            while (end + 1 < f.size && !(f[end] == 0.toByte() && f[end + 1] == 0.toByte())) end += 2
            if (end + 1 >= f.size) end = f.size
        } else {
            while (end < f.size && f[end] != 0.toByte()) end++
        }
        val cs = when (enc) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(f, start, end - start, cs) to minOf(f.size, end + if (wide) 2 else 1)
    }

    private fun riff(s: Src, a: Acc, wav: Boolean) {
        a.lossless = true
        var p = 12L
        var count = 0
        while (p + 8 <= s.size && count++ < 10000) {
            val h = s.read(p, 8)
            if (h.size < 8) break
            val id = str(h, 0, 4)
            val n = if (wav) le(h, 4, 4) else be(h, 4, 4)
            if (wav && id == "fmt " && n >= 16) {
                val f = s.read(p + 8, 16)
                if (f.size == 16) {
                    a.rate = le(f, 4, 4).toInt()
                    val bytesPerSec = le(f, 8, 4)
                    a.bitrate = (bytesPerSec * 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    a.bits = le(f, 14, 2).toInt()
                    val format = le(f, 0, 2).toInt()
                    if (format != 1 && format != 3 && format != 0xfffe) a.lossless = false
                }
            } else if (!wav && id == "COMM" && n >= 18) {
                val f = s.read(p + 8, 18)
                if (f.size == 18) {
                    a.bits = be(f, 6, 2).toInt()
                    val exponent = be(f, 8, 2).toInt() and 0x7fff
                    val mantissa = be(f, 10, 8)
                    // 80-bit extended float; use unsigned conversion for the high bit.
                    val m = mantissa.toULong().toDouble()
                    a.rate = (m * Math.pow(2.0, (exponent - 16383 - 63).toDouble())).toInt()
                }
            } else if (id.equals("id3 ", true)) {
                id3(s, p + 8, a)
            }
            p += 8 + n + (n and 1)
        }
    }

    private fun mp4(s: Src, start: Long, end: Long, a: Acc, depth: Int) {
        if (depth > 10) return
        var p = start
        var count = 0
        while (p + 8 <= end && count++ < 20000) {
            val h = s.read(p, 8)
            if (h.size < 8) return
            var n = be(h, 0, 4)
            val type = str(h, 4, 4)
            var hs = 8
            if (n == 1L) {
                val ext = s.read(p + 8, 8)
                if (ext.size < 8) return
                n = be(ext, 0, 8)
                hs = 16
            } else if (n == 0L) n = end - p
            if (n < hs || p + n > end) return
            val body = p + hs
            when (type) {
                "moov", "udta", "ilst", "trak", "mdia", "minf", "stbl" -> mp4(s, body, p + n, a, depth + 1)
                "meta" -> mp4(s, body + 4, p + n, a, depth + 1)
                "----" -> {
                    if (n <= LIMIT) {
                        var q = body
                        var name = ""
                        var value = ""
                        while (q + 8 <= p + n) {
                            val ch = s.read(q, 8)
                            if (ch.size < 8) break
                            val cn = be(ch, 0, 4)
                            if (cn < 8 || q + cn > p + n) break
                            val ct = str(ch, 4, 4)
                            if (ct == "name" && cn >= 12) name = String(s.read(q + 12, (cn - 12).toInt()), Charsets.UTF_8)
                            if (ct == "data" && cn >= 16) value = String(s.read(q + 16, (cn - 16).toInt()), Charsets.UTF_8)
                            q += cn
                        }
                        if (name.isNotEmpty()) a.tag(name, value)
                    }
                }
                "stsd" -> {
                    var q = body + 8
                    while (q + 8 <= p + n) {
                        val ch = s.read(q, 8)
                        if (ch.size < 8) break
                        val cn = be(ch, 0, 4)
                        if (cn < 8 || q + cn > p + n) break
                        val ct = str(ch, 4, 4)
                        if ((ct == "mp4a" || ct == "alac") && cn >= 36) {
                            val f = s.read(q + 8, 28)
                            if (f.size == 28) {
                                a.bits = be(f, 18, 2).toInt()
                                a.rate = be(f, 24, 2).toInt()
                            }
                            a.lossless = ct == "alac"
                            if (ct == "alac" && cn >= 36 + 36) {
                                val al = s.read(q + 36, 36)
                                if (al.size == 36 && str(al, 4, 4) == "alac") {
                                    val bb = ByteBuffer.wrap(al).order(ByteOrder.BIG_ENDIAN)
                                    a.bits = u8(al, 17)
                                    a.rate = bb.getInt(32)
                                }
                            }
                        }
                        q += cn
                    }
                }
            }
            p += n
        }
    }

    private fun ogg(s: Src, a: Acc) {
        var p = 0L
        val packet = java.io.ByteArrayOutputStream()
        var pages = 0
        while (p + 27 <= s.size && pages++ < 512) {
            val h = s.read(p, 27)
            if (h.size < 27 || str(h, 0, 4) != "OggS") return
            val segCount = u8(h, 26)
            val lacing = s.read(p + 27, segCount)
            if (lacing.size != segCount) return
            var q = p + 27 + segCount
            for (l in lacing) {
                val n = l.toInt() and 255
                val b = s.read(q, n)
                if (b.size != n || packet.size() + n > LIMIT) return
                packet.write(b)
                q += n
                if (n < 255) {
                    val data = packet.toByteArray()
                    packet.reset()
                    when {
                        data.size >= 16 && data[0] == 1.toByte() && str(data, 1, 6) == "vorbis" -> {
                            a.rate = le(data, 12, 4).toInt()
                            if (data.size >= 28) a.bitrate = le(data, 20, 4).toInt().coerceAtLeast(0)
                            a.lossless = false
                        }
                        data.size >= 7 && data[0] == 3.toByte() && str(data, 1, 6) == "vorbis" -> {
                            vorbis(data, 7, a); return
                        }
                        data.size >= 16 && str(data, 0, 8) == "OpusHead" -> {
                            a.rate = 48000
                            a.lossless = false
                        }
                        data.size >= 8 && str(data, 0, 8) == "OpusTags" -> {
                            vorbis(data, 8, a); return
                        }
                    }
                }
            }
            p = q
        }
    }
}

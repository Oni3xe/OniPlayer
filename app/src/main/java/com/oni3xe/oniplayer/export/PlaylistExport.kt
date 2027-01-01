package com.oni3xe.oniplayer.export

import java.security.MessageDigest
import java.util.Base64

/** Export formats Oni3xe approved for v1 (no PLS / XSPF). */
enum class ExportFormat(val ext: String, val mime: String, val label: String, val blurb: String) {
    M3U("m3u", "audio/x-mpegurl", "M3U", "PLAIN\nPATH LIST"),
    M3U8("m3u8", "audio/x-mpegurl", "M3U8", "UTF-8\n+ #EXTINF"),
    JSON("json", "application/json", "JSON", "FULL TAGS\n+ ARTWORK"),
}

/** How each entry's file is written: relative to the playlist file, absolute, or the bare file name. */
enum class PathMode(val label: String) { RELATIVE("Relative"), ABSOLUTE("Absolute"), FILENAME("Filename") }

data class ExportOptions(
    val format: ExportFormat = ExportFormat.M3U8,
    val paths: PathMode = PathMode.RELATIVE,
    /** #EXTINF lines (M3U / M3U8). */
    val extinf: Boolean = true,
    /** #PLAYLIST name header (M3U / M3U8). */
    val header: Boolean = true,
    /** Embed album artwork as base64 (JSON only). */
    val embedArtwork: Boolean = true,
    /** Additional matching data for OniPlayer; other players ignore these M3U comment lines. */
    val extended: Boolean = false,
)

/** One embedded picture: raw bytes and MIME type. */
class ExportArt(val mime: String, val bytes: ByteArray)

/** One entry. [path] is the file's path under the music root ("Artist/Album/03 Song.flac"). */
data class ExportTrack(
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNo: Int,
    val discNo: Int,
    val durationMs: Long,
    val path: String,
    val size: Long = 0,
    val mbid: String = "",
    val isrc: String = "",
)

/**
 * Where the playlist file and the music live, for path modes. [rootAbsolute] is the music root as a
 * device path ("/storage/emulated/0/Music") or null when unknown; [destDir] is the playlist's folder
 * relative to the music root ("Playlists"), or null when it was saved outside the root.
 */
data class ExportPlace(val rootAbsolute: String?, val destDir: String?)

/** The rendered file. */
class ExportResult(val fileName: String, val mime: String, val bytes: ByteArray, val text: String) {
    val lineCount: Int get() = if (text.isEmpty()) 0 else text.trimEnd('\n').count { it == '\n' } + 1
}

/**
 * Pure writers for M3U, M3U8 and JSON. M3U is ISO-8859-1 (unmappable characters become '?'),
 * M3U8 and JSON are UTF-8 without a BOM.
 *
 * JSON schema "oniplayer.playlist/1":
 * {
 *   "schema": "oniplayer.playlist/1", "name": "...", "exported": "2026-12-11T20:47:00Z", "count": 11,
 *   "artwork": { "<sha1>": { "mime": "image/jpeg", "base64": "..." } },   (only when embedded; one entry per distinct picture)
 *   "tracks": [ { "title", "artist", "album", "albumArtist", "track", "disc", "durationMs", "path", "art": "<sha1>" or null } ]
 * }
 */
object PlaylistExporter {
    const val JSON_SCHEMA = "oniplayer.playlist/1"

    fun fileName(name: String, format: ExportFormat): String = safeName(name) + "." + format.ext

    /** File-system safe name: no path separators or reserved characters; never empty. */
    fun safeName(name: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim('.', ' ').ifEmpty { "playlist" }.take(120)

    fun render(
        name: String,
        tracks: List<ExportTrack>,
        options: ExportOptions,
        place: ExportPlace,
        exportedAtIso: String = "",
        art: (ExportTrack) -> ExportArt? = { null },
    ): ExportResult {
        val text = when (options.format) {
            ExportFormat.M3U, ExportFormat.M3U8 -> m3u(name, tracks, options, place)
            ExportFormat.JSON -> json(name, tracks, options, place, exportedAtIso, art)
        }
        val bytes = if (options.format == ExportFormat.M3U) text.toByteArray(Charsets.ISO_8859_1) else text.toByteArray(Charsets.UTF_8)
        return ExportResult(fileName(name, options.format), options.format.mime, bytes, text)
    }

    private fun m3u(name: String, tracks: List<ExportTrack>, o: ExportOptions, place: ExportPlace): String = buildString {
        if (o.extinf || o.header || o.extended) append("#EXTM3U\n")
        if (o.header) append("#PLAYLIST:").append(oneLine(name)).append('\n')
        for (t in tracks) {
            if (o.extinf) {
                val secs = if (t.durationMs > 0) (t.durationMs + 500) / 1000 else -1
                append("#EXTINF:").append(secs).append(',').append(oneLine(t.artist)).append(" - ").append(oneLine(t.title)).append('\n')
            }
            if (o.extended) {
                val safe = o.format == ExportFormat.M3U
                fun field(key: String, value: String) {
                    if (value.isNotBlank()) append(key).append(':').append(PlaylistImporter.encodeField(value, safe)).append('\n')
                }
                field("#EXTALB", t.album)
                if (t.durationMs > 0) field("#EXT-ONI-DURATION", t.durationMs.toString())
                if (t.size > 0) field("#EXT-ONI-SIZE", t.size.toString())
                field("#EXT-ONI-REL", t.path)
                field("#EXT-ONI-MBID", t.mbid)
                field("#EXT-ONI-ISRC", t.isrc)
            }
            append(entryPath(t.path, o.paths, place)).append('\n')
        }
    }

    private fun json(name: String, tracks: List<ExportTrack>, o: ExportOptions, place: ExportPlace, at: String, art: (ExportTrack) -> ExportArt?): String {
        val pics = LinkedHashMap<String, ExportArt>()
        val refs = tracks.map { t ->
            if (!o.embedArtwork) null else art(t)?.let { a -> sha1(a.bytes).also { pics.putIfAbsent(it, a) } }
        }
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"schema\": ").append(q(JSON_SCHEMA)).append(",\n")
        sb.append("  \"name\": ").append(q(name)).append(",\n")
        if (at.isNotEmpty()) sb.append("  \"exported\": ").append(q(at)).append(",\n")
        sb.append("  \"count\": ").append(tracks.size).append(",\n")
        if (o.embedArtwork) {
            sb.append("  \"artwork\": {")
            if (pics.isEmpty()) sb.append("},\n") else {
                sb.append('\n')
                pics.entries.forEachIndexed { i, (k, a) ->
                    sb.append("    ").append(q(k)).append(": { \"mime\": ").append(q(a.mime)).append(", \"base64\": ")
                        .append(q(Base64.getEncoder().encodeToString(a.bytes))).append(" }")
                    sb.append(if (i < pics.size - 1) ",\n" else "\n")
                }
                sb.append("  },\n")
            }
        }
        sb.append("  \"tracks\": [")
        if (tracks.isEmpty()) sb.append("]\n") else {
            sb.append('\n')
            tracks.forEachIndexed { i, t ->
                sb.append("    { \"title\": ").append(q(t.title))
                    .append(", \"artist\": ").append(q(t.artist))
                    .append(", \"album\": ").append(q(t.album))
                    .append(", \"albumArtist\": ").append(q(t.albumArtist))
                    .append(", \"track\": ").append(t.trackNo)
                    .append(", \"disc\": ").append(t.discNo)
                    .append(", \"durationMs\": ").append(t.durationMs)
                    .append(", \"path\": ").append(q(entryPath(t.path, o.paths, place)))
                if (o.extended) {
                    if (t.size > 0) sb.append(", \"size\": ").append(t.size)
                    sb.append(", \"relativePath\": ").append(q(t.path))
                    if (t.mbid.isNotBlank()) sb.append(", \"mbid\": ").append(q(t.mbid))
                    if (t.isrc.isNotBlank()) sb.append(", \"isrc\": ").append(q(t.isrc))
                }
                if (o.embedArtwork) sb.append(", \"art\": ").append(refs[i]?.let(::q) ?: "null")
                sb.append(" }").append(if (i < tracks.size - 1) ",\n" else "\n")
            }
            sb.append("  ]\n")
        }
        sb.append("}\n")
        return sb.toString()
    }

    /** One entry's path for [mode]. Relative falls back to absolute (then the root-relative path) when the playlist sits outside the root. */
    fun entryPath(path: String, mode: PathMode, place: ExportPlace): String = when (mode) {
        PathMode.FILENAME -> path.substringAfterLast('/')
        PathMode.ABSOLUTE -> absolute(path, place)
        PathMode.RELATIVE -> place.destDir?.let { relative(path, it) } ?: absolute(path, place)
    }

    private fun absolute(path: String, place: ExportPlace): String = place.rootAbsolute?.let { join(it, path) } ?: path

    /** [path] (under the root) seen from [fromDir] (also under the root), with ../ steps. */
    fun relative(path: String, fromDir: String): String {
        val target = path.split('/').filter { it.isNotEmpty() }
        val from = fromDir.split('/').filter { it.isNotEmpty() }
        var common = 0
        while (common < from.size && common < target.size - 1 && from[common] == target[common]) common++
        val ups = List(from.size - common) { ".." }
        return (ups + target.drop(common)).joinToString("/")
    }

    private fun join(a: String, b: String) = a.trimEnd('/') + "/" + b.trimStart('/')

    private fun oneLine(s: String) = s.replace('\n', ' ').replace('\r', ' ')

    private fun sha1(b: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    /** JSON string literal. */
    fun q(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}

/** Device paths from SAF document ids (externalstorage provider: "primary:Music/Rock"). */
object SafPaths {
    /** "primary:Music" -> "/storage/emulated/0/Music"; "1A2B-3C4D:" -> "/storage/1A2B-3C4D". Null when not a volume id. */
    fun absolute(docId: String): String? {
        val vol = docId.substringBefore(':', "")
        // Only externalstorage volume ids: "primary" or an SD card / USB UUID ("1A2B-3C4D").
        if (!vol.equals("primary", ignoreCase = true) && !Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(vol)) return null
        val rest = docId.substringAfter(':').trim('/')
        val base = if (vol.equals("primary", ignoreCase = true)) "/storage/emulated/0" else "/storage/$vol"
        return if (rest.isEmpty()) base else "$base/$rest"
    }

    /** The folder of [docId] relative to [rootDocId], or null when it is not inside the root (or another volume). */
    fun relativeDir(rootDocId: String, docId: String): String? {
        if (rootDocId.substringBefore(':') != docId.substringBefore(':')) return null
        val root = rootDocId.substringAfter(':').trim('/')
        val dir = docId.substringAfter(':').substringBeforeLast('/', "").trim('/')
        return when {
            root.isEmpty() -> dir
            dir == root -> ""
            dir.startsWith("$root/") -> dir.removePrefix("$root/")
            else -> null
        }
    }
}

/** M3U / M3U8 import: the entries, without comments; Windows separators normalised. */
object M3uParser {
    fun entries(text: String): List<String> = text.lineSequence()
        .map { it.trim().removePrefix("\uFEFF") }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.replace('\\', '/') }
        .toList()

    /**
     * Matches each entry to a library path (root-relative): normalized path, then a unique file name.
     * Ambiguous and unmatched entries are dropped. Returns indexes into [libraryPaths].
     */
    fun match(entries: List<String>, libraryPaths: List<String>): List<Int> {
        val library = libraryPaths.mapIndexed { i, p ->
            com.oni3xe.oniplayer.data.Track(
                uri = "library:" + i, title = "", artist = "", album = "", albumArtist = "",
                trackNo = 0, discNo = 0, durationMs = 0,
                folder = p.substringBeforeLast('/', ""), fileName = p.substringAfterLast('/'),
                size = 0, modified = 0,
            )
        }
        return PlaylistImporter.match(entries.mapIndexed { i, e -> ImportEntry(i + 1, e) }, library).matched
    }
}

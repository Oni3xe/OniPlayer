package com.oni3xe.oniplayer.export

import com.oni3xe.oniplayer.data.Track
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import org.json.JSONObject

/** One playlist entry with whatever tags the exported file carried. [position] is 1-based. */
data class ImportEntry(
    val position: Int,
    val path: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    /** M3U #EXTINF "<artist> - <title>"; either side may itself contain " - ". */
    val extinf: String? = null,
    val size: Long = 0,
    /** Path under the exporting app's music root (#EXT-ONI-REL). */
    val relativePath: String = "",
    val mbids: List<String> = emptyList(),
    val isrc: String = "",
) {
    val label: String
        get() = when {
            !extinf.isNullOrBlank() -> extinf
            title.isNotBlank() && artist.isNotBlank() -> artist + " - " + title
            title.isNotBlank() -> title
            else -> path
        }
}

data class ImportPlaylist(val name: String?, val entries: List<ImportEntry>)

enum class ImportMatchKind { Path, RelativePath, StrongId, Filename, Metadata, Fuzzy, Manual }
enum class ImportConfidence { High, Medium, None }

data class TrackIdentity(
    val mbids: List<String> = emptyList(),
    val isrc: String = "",
    val bitDepth: Int = 0,
    val sampleRate: Int = 0,
    val bitrate: Int = 0,
    val lossless: Boolean? = null,
)

/** Score is 0..100. */
data class ImportCandidate(val index: Int, val score: Int, val kind: ImportMatchKind)

data class ImportDecision(val confidence: ImportConfidence, val candidates: List<ImportCandidate>)

data class ImportResult(
    val entries: List<ImportEntry>,
    /** One library index (or null) per entry, in playlist order. */
    val matches: List<Int?>,
    val kinds: List<ImportMatchKind?>,
    val decisions: List<ImportDecision> = matches.mapIndexed { i, m ->
        if (m != null) ImportDecision(ImportConfidence.High, listOf(ImportCandidate(m, 90, kinds[i] ?: ImportMatchKind.Metadata)))
        else ImportDecision(ImportConfidence.None, emptyList())
    },
) {
    val review: List<ImportEntry> get() = entries.filterIndexed { i, _ -> decisions[i].confidence == ImportConfidence.Medium }
    val notFound: List<ImportEntry> get() = entries.filterIndexed { i, _ -> decisions[i].confidence == ImportConfidence.None }
    val summary: String get() = matches.filterNotNull().size.toString() + " matched, " + review.size + " to review, " + notFound.size + " not found"
    val matched: List<Int> get() = matches.filterNotNull()
    val unmatched: List<ImportEntry> get() = entries.filterIndexed { i, _ -> matches[i] == null }
}

/** Reads every format OniPlayer releases export: M3U (ISO-8859-1), M3U8 and JSON. */
object PlaylistImporter {
    const val DURATION_TOLERANCE_MS = 3_000L

    fun decode(bytes: ByteArray): String {
        fun utf8(): String = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        val text = try {
            if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            else if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else utf8()
        } catch (_: java.nio.charset.CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1)
        }
        return text.removePrefix("\uFEFF")
    }

    fun parse(bytes: ByteArray): ImportPlaylist = parse(decode(bytes))

    fun parse(text: String): ImportPlaylist {
        val clean = text.removePrefix("\uFEFF")
        if (clean.trimStart().startsWith("{")) {
            val o = JSONObject(clean)
            val schema = o.optString("schema", "")
            require(schema.isEmpty() || schema == PlaylistExporter.JSON_SCHEMA) { "Unsupported playlist schema" }
            val arr = o.getJSONArray("tracks")
            val entries = List(arr.length()) { i ->
                val t = arr.getJSONObject(i)
                fun s(key: String): String = if (!t.has(key) || t.isNull(key)) "" else t.optString(key, "")
                ImportEntry(
                    i + 1, s("path"), s("title"), s("artist"), s("album"), t.optLong("durationMs", 0).coerceAtLeast(0),
                    size = t.optLong("size", 0).coerceAtLeast(0),
                    relativePath = s("relativePath"),
                    mbids = listOf(s("mbid")).filter { it.isNotBlank() }.flatMap { it.split(';') },
                    isrc = s("isrc"),
                )
            }
            val name = if (o.isNull("name")) null else o.optString("name", "").ifBlank { null }
            return ImportPlaylist(name, entries)
        }

        var name: String? = null
        var info: String? = null
        var duration = 0L
        var preciseDuration = 0L
        var album = ""
        var size = 0L
        var relative = ""
        var mbids = ArrayList<String>()
        var isrc = ""
        val entries = ArrayList<ImportEntry>()
        for (raw in clean.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF").trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#PLAYLIST:", ignoreCase = true) -> name = line.substringAfter(':').trim().ifBlank { null }
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val body = line.substringAfter(':')
                    val comma = body.indexOf(',')
                    val seconds = (if (comma >= 0) body.substring(0, comma) else body).trim().substringBefore(' ').toDoubleOrNull()
                    duration = if (seconds != null && seconds.isFinite() && seconds > 0) (seconds * 1000).toLong() else 0
                    info = if (comma >= 0) body.substring(comma + 1).trim().ifBlank { null } else null
                }
                line.startsWith("#EXTALB:", ignoreCase = true) -> album = decodeField(line.substringAfter(':').trim())
                line.startsWith("#EXT-ONI-", ignoreCase = true) -> {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).uppercase(Locale.ROOT)
                        val value = line.substring(colon + 1).trim()
                        when (key) {
                            "#EXT-ONI-ALBUM" -> album = decodeField(value)
                            "#EXT-ONI-DURATION" -> preciseDuration = value.toLongOrNull()?.coerceAtLeast(0) ?: 0
                            "#EXT-ONI-SIZE" -> size = value.toLongOrNull()?.coerceAtLeast(0) ?: 0
                            "#EXT-ONI-REL" -> relative = decodeField(value)
                            "#EXT-ONI-MBID" -> mbids.addAll(value.split(';').map { it.trim() }.filter { it.isNotEmpty() })
                            "#EXT-ONI-ISRC" -> isrc = value
                        }
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val pair = info?.let { splitExtinf(it).firstOrNull() }
                    entries += ImportEntry(
                        position = entries.size + 1,
                        path = line,
                        title = pair?.second ?: info.orEmpty(),
                        artist = pair?.first.orEmpty(),
                        album = album,
                        durationMs = if (preciseDuration > 0) preciseDuration else duration,
                        extinf = info,
                        size = size,
                        relativePath = relative,
                        mbids = mbids.toList(),
                        isrc = isrc,
                    )
                    info = null
                    duration = 0
                    preciseDuration = 0
                    album = ""
                    size = 0
                    relative = ""
                    mbids = ArrayList()
                    isrc = ""
                }
            }
        }
        return ImportPlaylist(name, entries)
    }

    /** Custom fields use UTF-8 percent-encoding only for a leading marker, so plain M3U stays lossless. */
    fun encodeField(s: String, asciiSafe: Boolean): String {
        val clean = s.replace('\n', ' ').replace('\r', ' ')
        if (!asciiSafe || Charsets.ISO_8859_1.newEncoder().canEncode(clean)) {
            return if (clean.startsWith("%UTF8%")) "%UTF8%" + escape(clean) else clean
        }
        return "%UTF8%" + escape(clean)
    }

    private fun escape(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val n = b.toInt() and 0xff
            val c = n.toChar()
            if (n < 128 && (c.isLetterOrDigit() || c in "/._- ")) append(c)
            else append('%').append("0123456789ABCDEF"[n shr 4]).append("0123456789ABCDEF"[n and 15])
        }
    }

    private fun decodeField(s: String): String =
        if (s.startsWith("%UTF8%")) {
            val body = s.substring(6)
            percentDecode(body) ?: body
        } else s

    private fun splitExtinf(s: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = s.indexOf(" - ")
        while (i >= 0) {
            out += s.substring(0, i) to s.substring(i + 3)
            i = s.indexOf(" - ", i + 3)
        }
        return out
    }

    /** Case, whitespace, punctuation and Latin diacritics do not distinguish tags. */
    fun normalizeMeta(s: String): String {
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder()
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp in 0x0300..0x036F -> Unit
                cp == 0x27 || cp == 0x2018 || cp == 0x2019 || cp == 0x02BC || cp == 0x60 -> Unit
                Character.isLetterOrDigit(cp) || Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                    Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt() -> sb.appendCodePoint(cp)
                else -> sb.append(' ')
            }
        }
        val normalized = Normalizer.normalize(sb.toString(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .trim().replace(WHITESPACE, " ")
        // Titles made only of symbols ("!!!") must not collapse into an empty tag.
        return normalized.ifEmpty {
            val original = Normalizer.normalize(s.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
            if (original.any { !it.isWhitespace() }) original else ""
        }
    }

    private val WHITESPACE = Regex("\\s+")
    private val PERCENT = Regex("%[0-9a-fA-F]{2}")
    private val PRIMARY = listOf(
        "/storage/emulated/0", "/storage/emulated/legacy", "/storage/self/primary",
        "/sdcard", "/mnt/sdcard", "/mnt/user/0/emulated/0", "/mnt/user/0/primary", "/mnt/shell/emulated/0",
    )
    private val SD_ID = Regex("^(?:primary|[0-9a-fA-F]{4}-[0-9a-fA-F]{4}):.*$")

    private fun lower(s: String) = s.lowercase(Locale.ROOT)
    private fun pathOf(t: Track) = if (t.folder.isEmpty()) t.fileName else t.folder + "/" + t.fileName

    fun percentDecode(s: String): String? {
        if (!PERCENT.containsMatchIn(s)) return null
        val out = ByteArrayOutputStream()
        var start = 0
        for (m in PERCENT.findAll(s)) {
            out.write(s.substring(start, m.range.first).toByteArray(Charsets.UTF_8))
            out.write(m.value.substring(1).toInt(16))
            start = m.range.last + 1
        }
        out.write(s.substring(start).toByteArray(Charsets.UTF_8))
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(out.toByteArray())).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    /** Canonical path: NFC, '/' separators, resolved '.' and '..', one name for primary storage. */
    fun normalizePath(raw: String): String {
        var s = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC).replace('\\', '/')
        val sd = lower(s)
        if (SD_ID.matches(s)) {
            val vol = s.substringBefore(':')
            val rest = s.substringAfter(':').trimStart('/')
            s = (if (vol.equals("primary", true)) "/storage/emulated/0" else "/storage/" + vol) + if (rest.isEmpty()) "" else "/" + rest
        } else {
            for (p in PRIMARY) {
                if (sd == p || sd.startsWith(p + "/")) {
                    s = "/storage/emulated/0" + s.substring(p.length)
                    break
                }
            }
        }
        val absolute = s.startsWith("/")
        val parts = ArrayList<String>()
        for (seg in s.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty() && parts.last() != "..") parts.removeAt(parts.lastIndex)
                    else if (!absolute) parts += ".."
                else -> parts += seg
            }
        }
        val joined = parts.joinToString("/")
        return if (absolute) "/" + joined else joined
    }

    /** Normalized path variants: the literal path first, then a percent-decoded one for plain paths. */
    private fun variants(raw: String): List<String> {
        val s = raw.trim()
        val l = lower(s)
        if (l.startsWith("file:")) {
            val encoded = when {
                l.startsWith("file://localhost/") -> s.substring("file://localhost".length)
                l.startsWith("file://") -> s.substring("file://".length)
                else -> s.substring("file:".length)
            }
            return listOf(normalizePath(percentDecode(encoded) ?: encoded))
        }
        if (l.startsWith("content://")) {
            val prefix = "content://com.android.externalstorage.documents/"
            if (l.startsWith(prefix)) {
                val rest = s.substring(prefix.length)
                val doc = when {
                    rest.startsWith("document/") -> rest.substringAfter("document/")
                    rest.contains("/document/") -> rest.substringAfterLast("/document/")
                    else -> return emptyList()
                }
                return listOf(normalizePath(percentDecode(doc) ?: doc))
            }
            return emptyList()
        }
        val literal = normalizePath(s)
        val decoded = percentDecode(s)?.let { normalizePath(it) }
        return if (decoded != null && decoded != literal) listOf(literal, decoded) else listOf(literal)
    }

    private fun stripParents(s: String): String = s.split('/').dropWhile { it == ".." }.joinToString("/")

    private fun under(path: String, root: String, ignoreCase: Boolean): String? {
        if (root == "/") return path.trimStart('/')
        if (path.length > root.length && path[root.length] == '/' &&
            path.regionMatches(0, root, 0, root.length, ignoreCase = ignoreCase)
        ) return path.substring(root.length + 1)
        return null
    }

    private fun volume(path: String): String? {
        if (!path.startsWith("/")) return null
        val p = lower(path).split('/').filter { it.isNotEmpty() }
        return when {
            p.size >= 3 && p[0] == "storage" && p[1] == "emulated" -> p.take(3).joinToString("/")
            p.size >= 2 && p[0] == "storage" -> p.take(2).joinToString("/")
            else -> p.firstOrNull()
        }
    }

    private data class Meta(val artist: String, val album: String, val title: String)

    private fun meta(e: ImportEntry): List<Meta> {
        val pairs = e.extinf?.let { splitExtinf(it) }?.takeIf { it.isNotEmpty() } ?: listOf(e.artist to e.title)
        return pairs.map { (a, t) -> Meta(normalizeMeta(a), normalizeMeta(e.album), normalizeMeta(t)) }
    }

    private fun durationCompatible(a: Long, b: Long) = a <= 0 || b <= 0 || abs(a - b) <= DURATION_TOLERANCE_MS

    private val BRACKET = Regex("""\s*[\[(]([^\])]*)[\])]""")
    private val EDITION = Regex("""^(?:(?:\d{4}\s+)?(?:digital(?:ly)?\s+)?remaster(?:ed)?(?:\s+(?:version|\d{4}))?|\d+\s+version|(?:single|album|radio)\s+version|(?:feat|ft|featuring)\.?[\s,:].*|(?:with)\s+.+)$""", RegexOption.IGNORE_CASE)
    private val FEAT = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val TRACK_NUMBER = Regex("""^\d{1,3}(?:\s*[-._]\s*|\s+)""")
    private val VERSION = Regex("""\b(live|remix|acoustic|instrumental|karaoke|demo|unplugged|cover)\b""")

    /** Normalized tag for matching; removes edition and featured-artist suffixes but keeps live/remix distinctions. */
    fun normalizeSong(s: String): String {
        var v = BRACKET.replace(s) { m ->
            val inner = m.groupValues[1].trim()
            if (EDITION.matches(inner) && !VERSION.containsMatchIn(inner.lowercase(Locale.ROOT))) " " else m.value
        }.trim()
        v = FEAT.replace(v, "")
        v = v.replace("&", " and ")
            .replace("ø", "o").replace("Ø", "O")
            .replace("ł", "l").replace("Ł", "L")
            .replace("đ", "d").replace("Đ", "D")
            .replace("ß", "ss").replace("æ", "ae").replace("Æ", "AE")
            .replace("œ", "oe").replace("Œ", "OE")
        val folded = normalizeMeta(v)
        return if (folded.startsWith("the ") && folded.length > 4) folded.substring(4).trim() else folded
    }

    private fun known(s: String): String =
        if (s.isBlank() || s.equals("<unknown>", true) || s.equals("Unknown", true)) "" else normalizeSong(s)

    private fun filename(v: String) = v.substringAfterLast('/')
    private fun ext(v: String): String {
        val n = filename(v)
        val dot = n.lastIndexOf('.')
        return if (dot > 0) lower(n.substring(dot + 1)) else ""
    }
    private fun stem(v: String): String {
        val n = filename(v)
        val dot = n.lastIndexOf('.')
        return if (dot > 0) n.substring(0, dot) else n
    }

    /** Artist/title pairs encoded as "Artist - Title" or "Artist - Title - Album". */
    private fun filenameMeta(path: String, album: String): List<Meta> {
        var base = stem(path)
        if (!base.contains(" - ")) return emptyList()
        if (Regex("""^\d{1,3}\s*[-._]\s+""").containsMatchIn(base)) base = base.replace(TRACK_NUMBER, "")
        val parts = base.split(" - ").map { it.trim() }
        if (parts.size < 2) return emptyList()
        val out = ArrayList<Meta>()
        for (i in 1 until parts.size) {
            val artist = parts.take(i).joinToString(" - ")
            val title = parts.drop(i).joinToString(" - ")
            out += Meta(known(artist), album, known(title))
            if (i < parts.size - 1) {
                for (j in i + 1 until parts.size) {
                    // Drop a trailing album only when it agrees with a known album, or when it is the final segment.
                    out += Meta(known(artist), album, known(parts.subList(i, j).joinToString(" - ")))
                }
            }
        }
        return out.filter { it.artist.isNotEmpty() && it.title.isNotEmpty() }.distinct().take(8)
    }

    private fun directMeta(e: ImportEntry): List<Meta> {
        val pairs = e.extinf?.let { splitExtinf(it) }?.takeIf { it.isNotEmpty() } ?: listOf(e.artist to e.title)
        return pairs.map { (a, t) -> Meta(known(a), known(e.album), known(t)) }
            .filter { it.artist.isNotEmpty() && it.title.isNotEmpty() }
    }

    private fun tokens(s: String): Set<String> = s.split(' ').filter { it.isNotEmpty() }.toSet()

    private fun tokenSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val x = tokens(a)
        val y = tokens(b)
        val common = x.intersect(y).size.toDouble()
        if (common == 0.0) return 0.0
        val dice = 2.0 * common / (x.size + y.size)
        val containment = common / minOf(x.size, y.size)
        return 0.75 * dice + 0.25 * containment
    }

    private fun levSimilarity(a: String, b: String): Double {
        if (a == b) return if (a.isEmpty()) 0.0 else 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.length > 160 || b.length > 160) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    private fun similarity(a: String, b: String): Double {
        if (a == b) return if (a.isEmpty()) 0.0 else 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val x = tokens(a)
        val y = tokens(b)
        if (x.size == 1 && y.size == 1) {
            // Character similarity catches a small typo without letting unrelated short titles pass.
            return if (minOf(a.length, b.length) >= 5) levSimilarity(a, b) else 0.0
        }
        val t = tokenSimilarity(a, b)
        // Compare individual words so a typo in one word still counts, without making every
        // title that merely shares a common word look like the same song.
        if (x.size > 20 || y.size > 20) return t
        var soft = 0.0
        val remaining = y.toMutableList()
        for (u in x) {
            if (remaining.remove(u)) soft += 1.0
        }
        val left = x.filter { it !in y }
        for (u in left) {
            var best = 0.0
            var index = -1
            for (j in remaining.indices) {
                val v = remaining[j]
                if (minOf(u.length, v.length) < 4 || abs(u.length - v.length) > maxOf(u.length, v.length) / 3) continue
                val sim = levSimilarity(u, v)
                if (sim >= 0.75 && sim > best) {
                    best = sim
                    index = j
                }
            }
            if (index >= 0) {
                soft += best
                remaining.removeAt(index)
            }
        }
        val dice = 2.0 * soft / (x.size + y.size)
        val containment = soft / minOf(x.size, y.size)
        return maxOf(t, 0.75 * dice + 0.25 * containment)
    }

    private fun numbers(s: String): List<String> = Regex("""\d+""").findAll(s).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()
    private fun versions(s: String): Set<String> = VERSION.findAll(s).map { it.value }.toSet()

    private fun splitIds(values: Iterable<String>): Set<String> =
        values.flatMap { it.split(';', ',', '\u0000') }.map { lower(it.trim()) }.filter { it.isNotEmpty() }.toSet()

    private fun normalizeIsrc(s: String) = s.replace("-", "").replace(" ", "").uppercase(Locale.ROOT)

    /**
     * Tiered matcher. Stops at the first confident hit and records a confidence score for every candidate.
     * Medium-confidence and ambiguous entries are returned for review; nothing is silently discarded.
     */
    fun match(
        entries: List<ImportEntry>,
        library: List<Track>,
        rootAbsolute: String? = null,
        playlistDir: String? = null,
        identity: (Int) -> TrackIdentity = { library[it].identity() },
    ): ImportResult {
        val root = rootAbsolute?.let { normalizePath(it) }?.trimEnd('/')?.ifEmpty { "/" }
        val paths = library.map { normalizePath(pathOf(it)) }
        val folded = paths.map(::lower)
        val metas = library.map { Meta(known(it.artist), known(it.album), known(it.title)) }
        val fileMetas = library.map { filenameMeta(pathOf(it), known(it.album)) }
        val cachedIdentity = HashMap<Int, TrackIdentity>()
        fun ident(i: Int): TrackIdentity = cachedIdentity.getOrPut(i) { runCatching { identity(i) }.getOrDefault(TrackIdentity()) }

        val exact = HashMap<String, MutableList<Int>>()
        val insensitive = HashMap<String, MutableList<Int>>()
        val byName = HashMap<String, MutableList<Int>>()
        val primaryByTitle = HashMap<String, MutableList<Int>>()
        val fallbackByTitle = HashMap<String, MutableList<Int>>()
        val byUri = HashMap<String, MutableList<Int>>()
        val byToken = HashMap<String, MutableSet<Int>>()

        library.forEachIndexed { i, t ->
            exact.getOrPut(paths[i]) { ArrayList() } += i
            insensitive.getOrPut(folded[i]) { ArrayList() } += i
            byName.getOrPut(folded[i].substringAfterLast('/')) { ArrayList() } += i
            primaryByTitle.getOrPut(metas[i].title) { ArrayList() } += i
            fileMetas[i].map { it.title }.distinct().forEach { fallbackByTitle.getOrPut(it) { ArrayList() } += i }
            byUri.getOrPut(t.uri) { ArrayList() } += i
            val allTokens = HashSet<String>()
            allTokens += tokens(metas[i].title)
            allTokens += tokens(normalizeSong(stem(paths[i])))
            allTokens.forEach { byToken.getOrPut(it) { LinkedHashSet() } += i }
        }

        val mbidIndex = HashMap<String, MutableList<Int>>()
        val isrcIndex = HashMap<String, MutableList<Int>>()
        var idsLoaded = false
        fun loadIds() {
            if (idsLoaded) return
            idsLoaded = true
            library.indices.forEach { i ->
                val id = ident(i)
                splitIds(id.mbids).forEach { mbidIndex.getOrPut(it) { ArrayList() } += i }
                val isrc = normalizeIsrc(id.isrc)
                if (isrc.isNotEmpty()) isrcIndex.getOrPut(isrc) { ArrayList() } += i
            }
        }

        fun caseInsensitive(path: String): Boolean {
            val p = lower(path)
            val r = lower(root.orEmpty())
            fun androidShared(s: String) = s.startsWith("/storage/") || s == "/storage"
            return root == null || androidShared(r) || androidShared(p) || !path.startsWith("/")
        }

        fun sameSong(a: Int, b: Int): Boolean {
            if (a == b) return true
            val x = metas[a]
            val y = metas[b]
            if (!durationCompatible(library[a].durationMs, library[b].durationMs)) return false
            if (x.artist.isNotEmpty() && x.title.isNotEmpty() && y.artist.isNotEmpty() && y.title.isNotEmpty()) {
                return x.artist == y.artist && x.title == y.title
            }
            val fx = fileMetas[a].firstOrNull() ?: x
            val fy = fileMetas[b].firstOrNull() ?: y
            return fx.artist.isNotEmpty() && fx.title.isNotEmpty() && fx.artist == fy.artist && fx.title == fy.title
        }

        fun isLossless(i: Int, id: TrackIdentity): Boolean = id.lossless ?: (ext(paths[i]) in setOf("flac", "alac", "wav", "aif", "aiff"))

        val matches = ArrayList<Int?>(entries.size)
        val kinds = ArrayList<ImportMatchKind?>(entries.size)
        val decisions = ArrayList<ImportDecision>(entries.size)

        for (e in entries) {
            val direct = directMeta(e)
            val vs = variants(e.path)
            val relVariants = if (e.relativePath.isNotBlank()) variants(e.relativePath) else emptyList()
            val allPaths = (vs + relVariants).distinct()
            val entryAlbum = known(e.album)
            val filenameCandidates = allPaths.flatMap { filenameMeta(it, entryAlbum) }.distinct()
            val primary = if (direct.isNotEmpty()) direct else filenameCandidates
            val wantedFormat = ext(allPaths.firstOrNull().orEmpty())
            val eMbid = splitIds(e.mbids)
            val eIsrc = normalizeIsrc(e.isrc)

            fun idConflict(i: Int): Boolean {
                val id: TrackIdentity = when {
                    eMbid.isEmpty() && eIsrc.isEmpty() -> return false
                    idsLoaded -> ident(i)
                    else -> library[i].identity()
                }
                val mb = splitIds(id.mbids)
                val isrc = normalizeIsrc(id.isrc)
                if (eMbid.isNotEmpty() && mb.isNotEmpty() && eMbid.intersect(mb).isEmpty()) {
                    // The same recording may carry another ISRC; only treat different ISRCs or MBIDs as a conflict.
                    if (!(eIsrc.isNotEmpty() && isrc == eIsrc)) return true
                }
                if (eIsrc.isNotEmpty() && isrc.isNotEmpty() && eIsrc != isrc) {
                    if (!(eMbid.isNotEmpty() && eMbid.intersect(mb).isNotEmpty())) return true
                }
                return false
            }

            fun metaEqual(a: Meta, b: Meta) = a.artist.isNotEmpty() && a.title.isNotEmpty() && a.artist == b.artist && a.title == b.title

            fun metadataMatches(i: Int, fallback: Boolean = false): Boolean {
                if (!durationCompatible(e.durationMs, library[i].durationMs)) return false
                if (primary.any { metaEqual(it, metas[i]) }) return true
                if (!fallback) return false
                // Filename parsing is a fallback: do not let it override explicit, conflicting tags.
                val lm = if (metas[i].artist.isEmpty() || metas[i].title.isEmpty()) fileMetas[i] else emptyList<Meta>()
                if (primary.any { p -> lm.any { metaEqual(p, it) } }) return true
                val ef = if (direct.isEmpty()) emptyList() else filenameCandidates.filter { f ->
                    direct.any { d -> d.artist == f.artist || d.title == f.title }
                }
                if (ef.any { p -> metaEqual(p, metas[i]) || lm.any { metaEqual(p, it) } }) {
                    // Accept only if the explicit tags mostly agree with this library track.
                    return direct.any { d ->
                        (d.artist == metas[i].artist || similarity(d.artist, metas[i].artist) >= 0.8) &&
                            (d.title == metas[i].title || similarity(d.title, metas[i].title) >= 0.8)
                    }
                }
                return false
            }

            fun rank(c: List<Int>): List<Int> {
                val distinct = c.distinct()
                if (distinct.size <= 1) return distinct
                return distinct.sortedWith { a, b ->
                    val fa = wantedFormat.isNotEmpty() && ext(paths[a]) == wantedFormat
                    val fb = wantedFormat.isNotEmpty() && ext(paths[b]) == wantedFormat
                    when {
                        fa != fb -> if (fa) -1 else 1
                        else -> {
                            val ia = ident(a)
                            val ib = ident(b)
                            val la = isLossless(a, ia)
                            val lb = isLossless(b, ib)
                            var cmp = lb.compareTo(la)
                            if (cmp == 0) cmp = ib.bitDepth.compareTo(ia.bitDepth)
                            if (cmp == 0) cmp = ib.sampleRate.compareTo(ia.sampleRate)
                            if (cmp == 0) {
                                val ba = if (ia.bitrate > 0) ia.bitrate.toLong() else if (library[a].durationMs > 0) library[a].size * 8000 / library[a].durationMs else 0
                                val bb = if (ib.bitrate > 0) ib.bitrate.toLong() else if (library[b].durationMs > 0) library[b].size * 8000 / library[b].durationMs else 0
                                cmp = bb.compareTo(ba)
                            }
                            if (cmp == 0) cmp = folded[a].compareTo(folded[b])
                            if (cmp == 0) cmp = library[a].uri.compareTo(library[b].uri)
                            cmp
                        }
                    }
                }
            }

            var accepted: ImportDecision? = null
            val review = ArrayList<ImportCandidate>()

            fun addReview(c: List<Int>, score: Int, kind: ImportMatchKind) {
                for (i in rank(c)) if (review.none { it.index == i }) review += ImportCandidate(i, score.coerceIn(1, 79), kind)
            }

            /** Returns true when the tier produced an automatic match. */
            fun consider(candidates: List<Int>, score: Int, kind: ImportMatchKind, checkIds: Boolean = true): Boolean {
                var c = candidates.distinct()
                if (c.isEmpty()) return false
                if (checkIds) {
                    val safe = c.filterNot(::idConflict)
                    val conflicting = c.filter(::idConflict)
                    if (conflicting.isNotEmpty()) addReview(conflicting, 65, kind)
                    c = safe
                    if (c.isEmpty()) return false
                }
                if (c.size > 1 && entryAlbum.isNotEmpty()) {
                    val albumHits = c.filter { metas[it].album == entryAlbum }
                    if (albumHits.isNotEmpty()) c = albumHits
                }
                if (c.size == 1 || c.all { sameSong(c[0], it) }) {
                    val ranked = rank(c)
                    accepted = ImportDecision(ImportConfidence.High, ranked.take(3).map { ImportCandidate(it, score, kind) })
                    return true
                }
                addReview(c, minOf(score, 70), kind)
                return false
            }

            // (a) Exact normalized path.
            val uriHits = byUri[e.path.trim()].orEmpty()
            if (uriHits.isNotEmpty()) consider(uriHits, 100, ImportMatchKind.Path)

            for (v in if (accepted == null) vs else emptyList()) {
                val exactPaths = ArrayList<String>()
                if (v.startsWith("/")) {
                    if (root != null) under(v, root, ignoreCase = false)?.let { exactPaths += it }
                } else {
                    if (playlistDir != null) {
                        val resolved = normalizePath(if (playlistDir.isEmpty()) v else playlistDir.trimEnd('/') + "/" + v)
                        if (resolved != ".." && !resolved.startsWith("../")) exactPaths += resolved.trimStart('/')
                    }
                    exactPaths += stripParents(v)
                }
                for (d in exactPaths.distinct()) {
                    if (d.isEmpty()) continue
                    if (consider(exact[d].orEmpty(), 100, ImportMatchKind.Path)) break
                }
                if (accepted != null) break
                if (caseInsensitive(v)) {
                    val ci = ArrayList<String>(exactPaths)
                    if (v.startsWith("/") && root != null) under(v, root, ignoreCase = true)?.let { ci += it }
                    for (d in ci.distinct()) {
                        if (d.isEmpty()) continue
                        if (consider(insensitive[lower(d)].orEmpty(), 98, ImportMatchKind.Path)) break
                    }
                }
                if (accepted != null) break
            }

            // (b) Path relative to the music root, across storage volumes and devices.
            if (accepted == null) {
                for (v in relVariants) {
                    val d = stripParents(lower(v.trimStart('/')))
                    if (d.isNotEmpty() && consider(insensitive[d].orEmpty(), 97, ImportMatchKind.RelativePath)) break
                }
            }
            if (accepted == null) {
                for (v in allPaths) {
                    val lv = lower(v)
                    val absolute = lv.startsWith("/")
                    val rel = if (absolute) lv.trimStart('/') else stripParents(lv)
                    val relSeg = rel.split('/').filter { it.isNotEmpty() }
                    val candidates = byName[rel.substringAfterLast('/')].orEmpty()
                    var best = 0
                    val bestList = ArrayList<Int>()
                    for (i in candidates) {
                        val libSeg = folded[i].split('/')
                        var common = 0
                        while (common < relSeg.size && common < libSeg.size &&
                            relSeg[relSeg.lastIndex - common] == libSeg[libSeg.lastIndex - common]
                        ) common++
                        val whole = common == relSeg.size || common == libSeg.size
                        // Two agreeing parent folders also identify a relative path when both roots differ.
                        if (common >= 2 && (whole || common >= 3)) {
                            if (common > best) {
                                best = common
                                bestList.clear()
                            }
                            if (common == best) bestList += i
                        }
                    }
                    if (bestList.isNotEmpty() && consider(bestList, 95, ImportMatchKind.RelativePath)) break
                }
            }

            // (c) MusicBrainz recording/track IDs and ISRC.
            if (accepted == null && (eMbid.isNotEmpty() || eIsrc.isNotEmpty())) {
                loadIds()
                val byMbid = eMbid.flatMap { mbidIndex[it].orEmpty() }.distinct()
                if (byMbid.isEmpty() || !consider(byMbid, 96, ImportMatchKind.StrongId, checkIds = false)) {
                    if (eIsrc.isNotEmpty()) consider(isrcIndex[eIsrc].orEmpty(), 95, ImportMatchKind.StrongId, checkIds = false)
                }
            }

            fun compatibleEvidence(i: Int): Boolean {
                if (!durationCompatible(e.durationMs, library[i].durationMs)) return false
                if (primary.isEmpty()) return true
                val m = metas[i]
                val options = listOf(m) + fileMetas[i]
                return primary.any { p ->
                    options.any { q ->
                        val titleOk = p.title == q.title || (p.title.isNotEmpty() && q.title.isNotEmpty() &&
                            similarity(p.title, q.title) >= 0.65 &&
                            numbers(p.title) == numbers(q.title) && versions(p.title) == versions(q.title))
                        val artistOk = p.artist == q.artist || (p.artist.isNotEmpty() && q.artist.isNotEmpty() && similarity(p.artist, q.artist) >= 0.65)
                        (titleOk && artistOk) ||
                            (m.artist.isEmpty() && titleOk) ||
                            (m.title == normalizeSong(stem(paths[i])) && (artistOk || titleOk))
                    }
                }
            }

            // (d) Filename + file size.
            if (accepted == null) {
                val names = allPaths.map { lower(filename(it)) }.filter { it.isNotEmpty() }.distinct()
                if (e.size > 0) {
                    val c = names.flatMap { byName[it].orEmpty() }.distinct().filter { library[it].size == e.size }
                    val safe = c.filter(::compatibleEvidence)
                    if (safe.isNotEmpty()) consider(safe, 94, ImportMatchKind.Filename)
                    if (accepted == null) {
                        val unsafe = c.filterNot { it in safe }
                        if (unsafe.isNotEmpty()) addReview(unsafe, 55, ImportMatchKind.Filename)
                    }
                }
            }

            // (e) Normalized metadata.
            if (accepted == null) {
                val c = primary.flatMap { primaryByTitle[it.title].orEmpty() }.distinct().filter { metadataMatches(it) }
                consider(c, 90, ImportMatchKind.Metadata)
            }
            if (accepted == null) {
                val titles = (primary + filenameCandidates).map { it.title }.distinct()
                val c = titles.flatMap { primaryByTitle[it].orEmpty() + fallbackByTitle[it].orEmpty() }.distinct()
                    .filter { metadataMatches(it, fallback = true) }
                consider(c, 88, ImportMatchKind.Metadata)
            }

            // Older exports carry no file size. A unique identical filename remains useful, after metadata.
            if (accepted == null) {
                val names = allPaths.map { lower(filename(it)) }.filter { it.isNotEmpty() }.distinct()
                val c = names.flatMap { byName[it].orEmpty() }.distinct()
                val safe = c.filter { i ->
                    compatibleEvidence(i) && (e.size <= 0 || library[i].size <= 0 || e.size == library[i].size ||
                        primary.any { metaEqual(it, metas[i]) })
                }
                if (safe.isNotEmpty()) {
                    val supported = safe.all { i -> primary.isNotEmpty() && primary.any { metaEqual(it, metas[i]) } }
                    if (e.size <= 0 && (primary.isEmpty() || supported)) {
                        consider(safe, 85, ImportMatchKind.Filename)
                    } else if (e.size <= 0 && primary.isNotEmpty() && safe.size == 1 &&
                        primary.any { p -> p.artist == metas[safe[0]].artist } &&
                        durationCompatible(e.durationMs, library[safe[0]].durationMs)
                    ) {
                        // Same artist and unique filename, with a possibly edited title: leave for review.
                        addReview(safe, 72, ImportMatchKind.Filename)
                    } else {
                        addReview(safe, 65, ImportMatchKind.Filename)
                    }
                }
                val unsafe = c.filterNot { it in safe }
                if (accepted == null && unsafe.isNotEmpty()) {
                    for (i in unsafe) {
                        if (primary.isEmpty() || primary.any { p ->
                                similarity(p.title, metas[i].title) >= 0.5 && similarity(p.artist, metas[i].artist) >= 0.5
                            }) addReview(listOf(i), 50, ImportMatchKind.Filename)
                    }
                }
            }

            // (f) Fuzzy token-set similarity.
            if (accepted == null) {
                val queries = if (primary.isNotEmpty()) primary else allPaths.map {
                    Meta("", entryAlbum, known(stem(it)))
                }.filter { it.title.isNotEmpty() }

                val pool = LinkedHashSet<Int>()
                for (q in queries) {
                    (tokens(q.title)).forEach { tok -> byToken[tok]?.let { pool += it } }
                }
                // A typo in every token would miss the index; include a bounded scan for small libraries.
                if (pool.isEmpty() || library.size <= 2000) pool.addAll(library.indices)

                data class Scored(val i: Int, val score: Double, val strong: Boolean, val conflict: Boolean)
                val scored = ArrayList<Scored>()
                for (i in pool) {
                    val targets = ArrayList<Meta>(1 + fileMetas[i].size)
                    targets += metas[i]
                    if (metas[i].artist.isEmpty() || metas[i].title.isEmpty()) targets += fileMetas[i]
                    var best: Scored? = null
                    for (q in queries) for (m in targets) {
                        val ts = similarity(q.title, m.title)
                        val ars = if (q.artist.isEmpty()) {
                            tokenSimilarity(normalizeSong(stem(allPaths.firstOrNull().orEmpty())), normalizeSong(stem(paths[i])))
                        } else similarity(q.artist, m.artist)
                        val combined = if (q.artist.isEmpty()) maxOf(ts, ars) else 0.65 * ts + 0.35 * ars
                        val durOk = durationCompatible(e.durationMs, library[i].durationMs)
                        val distinct = numbers(q.title) != numbers(m.title) || versions(q.title) != versions(m.title) || idConflict(i)
                        val albumBonus = if (entryAlbum.isNotEmpty() && entryAlbum == m.album) 0.03 else 0.0
                        val s = (combined + albumBonus - (if (durOk) 0.0 else 0.25) - (if (distinct) 0.25 else 0.0)).coerceIn(0.0, 1.0)
                        val strong = q.artist.isNotEmpty() && !distinct && durOk &&
                            e.durationMs > 0 && library[i].durationMs > 0 &&
                            ts >= 0.85 && ars >= 0.85 && combined >= 0.88
                        if (best == null || s > best.score) best = Scored(i, s, strong, distinct)
                    }
                    best?.let { if (it.score >= 0.52) scored += it }
                }
                scored.sortWith(compareByDescending<Scored> { it.score }.thenBy { folded[it.i] }.thenBy { library[it.i].uri })
                if (scored.isNotEmpty()) {
                    val top = scored.first()
                    if (top.strong) {
                        val peers = scored.filter { it.strong && top.score - it.score <= 0.04 }
                        if (peers.all { sameSong(top.i, it.i) }) {
                            // A non-identical near peer that is almost as good makes the choice uncertain.
                            val rival = scored.firstOrNull { !sameSong(top.i, it.i) && top.score - it.score < 0.08 }
                            if (rival == null) consider(peers.map { it.i }, (top.score * 100).toInt().coerceIn(80, 89), ImportMatchKind.Fuzzy)
                        }
                    }
                    if (accepted == null) {
                        val diverse = ArrayList<Scored>()
                    for (candidate in scored) {
                        if (diverse.none { sameSong(it.i, candidate.i) }) diverse += candidate
                        if (diverse.size == 3) break
                    }
                    for (s in diverse) {
                            val score = (s.score * 100).toInt().coerceIn(40, 79)
                            val existing = review.indexOfFirst { it.index == s.i }
                            val candidate = ImportCandidate(s.i, score, ImportMatchKind.Fuzzy)
                            if (existing < 0) review += candidate
                            else if (score > review[existing].score) review[existing] = candidate
                        }
                    }
                }
            }

            // An identical filename is still worth showing for review, even when its tags conflict.
            if (accepted == null && review.isEmpty()) {
                val names = allPaths.map { lower(filename(it)) }.filter { it.isNotEmpty() }.distinct()
                val sameNames = names.flatMap { byName[it].orEmpty() }.distinct()
                if (sameNames.isNotEmpty()) addReview(sameNames, 40, ImportMatchKind.Filename)
            }

            val decision = accepted ?: if (review.isNotEmpty()) {
                ImportDecision(ImportConfidence.Medium, review.sortedByDescending { it.score }.take(3))
            } else ImportDecision(ImportConfidence.None, emptyList())

            decisions += decision
            if (decision.confidence == ImportConfidence.High) {
                matches += decision.candidates.first().index
                kinds += decision.candidates.first().kind
            } else {
                matches += null
                kinds += null
            }
        }
        return ImportResult(entries, matches, kinds, decisions)
    }
}

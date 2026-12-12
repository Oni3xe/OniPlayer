package com.oni3xe.oniplayer.data

import java.security.MessageDigest
import java.util.Locale

/** Reads exactly [length] bytes at [offset], or null when the file cannot be read (short, missing, denied). */
fun interface ChunkSource {
    fun read(offset: Long, length: Int): ByteArray?
}

/** Hashes a library file by uri and reported size; null = unreadable (never treat that as a match). */
typealias FileHasher = (uri: String, size: Long) -> String?

/**
 * A file's fingerprint: size + duration + normalized tags + a hash of two small audio chunks. The tag key
 * and the hash survive a move or rename; the SAF uri does not.
 */
object Fingerprint {
    const val CHUNK = 64 * 1024

    private val SPACES = Regex("\\s+")

    /** Lowercased, trimmed, whitespace collapsed. */
    fun normalize(s: String): String = s.lowercase(Locale.ROOT).trim().replace(SPACES, " ")

    /** title / artist / album / track number, normalized. */
    fun tagKey(title: String, artist: String, album: String, trackNo: Int): String =
        listOf(normalize(title), normalize(artist), normalize(album), trackNo.toString()).joinToString("\u0001")

    /**
     * SHA-256 over the size and the first and middle [CHUNK] bytes (the whole file when it is smaller).
     * Null when the size is unknown or either chunk cannot be read in full.
     */
    fun chunkHash(size: Long, source: ChunkSource): String? {
        if (size <= 0) return null
        val len = minOf(CHUNK.toLong(), size).toInt()
        val midOffset = ((size - CHUNK) / 2).coerceAtLeast(0)
        val midLen = minOf(CHUNK.toLong(), size - midOffset).toInt()
        val first = source.read(0, len)?.takeIf { it.size == len } ?: return null
        val mid = source.read(midOffset, midLen)?.takeIf { it.size == midLen } ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        md.update(size.toString().toByteArray())
        md.update(first)
        md.update(mid)
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Pairs library rows whose file is gone with rows whose file exists and carries the same fingerprint. Pure: only
 * rows whose size, duration and tags already match are ever hashed, and each live row is the primary partner of
 * at most one gone row, so two files that both exist are never merged by this class.
 */
object TrackMatcher {
    data class Pair(val gone: Track, val found: Track)

    /**
     * [unreadable]: live files that matched on size, duration and tags but could not be hashed.
     * [blocked]: gone rows with a stored hash that had such a candidate: they cannot be judged yet (kept, not pruned).
     */
    data class Result(val pairs: List<Pair>, val unreadable: Int, val blocked: Set<String>)

    private fun key(t: Track) = Triple(t.size, t.durationMs, t.tagKey)

    private fun leaf(folder: String) = folder.substringAfterLast('/')

    /**
     * [hashOf] returns a file's chunk hash (stored or computed), or null when unreadable. A gone row with a stored
     * hash must match it exactly (the old file is gone, so its stored hash is all there is). A gone row without
     * one falls back to size + duration + tags, which needs no read at all. Ambiguity is settled deterministically
     * (a file new in this scan first, same file name, then same folder name, then uri order) and a live row is never primary for two gone rows.
     */
    fun match(gone: List<Track>, found: List<Track>, fresh: Set<String> = emptySet(), hashOf: (Track) -> String?): Result {
        val foundBy = found.groupBy(::key)
        val unreadable = HashSet<String>()
        val blocked = HashSet<String>()
        val used = HashSet<String>()
        val primary = LinkedHashMap<String, Track>() // gone.uri -> live row
        val candidates = HashMap<String, List<Track>>()
        // Hashed rows first: they can only match their own audio, a hashless row would take anything.
        val order = gone.sortedWith(compareBy<Track>({ it.chunkHash.isEmpty() }, { it.uri }))
        for (g in order) {
            candidates[g.uri] = foundBy[key(g)].orEmpty().sortedWith(compareBy({ it.uri !in fresh }, { it.uri })).filter { f ->
                if (f.uri == g.uri) return@filter false
                if (g.chunkHash.isEmpty()) return@filter true
                val h = hashOf(f)
                if (h == null) { unreadable += f.uri; blocked += g.uri; false } else g.chunkHash == h
            }
        }
        // Pass 1: same file name (a pure move). Pass 2: anything compatible (a rename), nearest folder name first.
        for (g in order) {
            val f = candidates.getValue(g.uri).firstOrNull { it.uri !in used && it.fileName == g.fileName } ?: continue
            used += f.uri; primary[g.uri] = f
        }
        for (g in order) {
            if (g.uri in primary) continue
            val f = candidates.getValue(g.uri).filter { it.uri !in used }
                .sortedWith(compareByDescending<Track> { leaf(it.folder) == leaf(g.folder) }.thenBy { it.uri !in fresh }.thenBy { it.uri }).firstOrNull() ?: continue
            used += f.uri; primary[g.uri] = f
        }
        // Hashed gone rows left over (a second dead copy of the same audio) fold into the first compatible live row, so
        // their playlist entries and plays are kept. A hashless row left over is ambiguous: it is not assigned twice.
        val pairs = order.mapNotNull { g ->
            val f = primary[g.uri] ?: if (g.chunkHash.isNotEmpty()) candidates.getValue(g.uri).firstOrNull() else null
            f?.let { Pair(g, it) }
        }
        return Result(pairs, unreadable.size, blocked - pairs.map { it.gone.uri }.toSet())
    }
}

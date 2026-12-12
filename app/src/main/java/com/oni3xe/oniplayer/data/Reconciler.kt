package com.oni3xe.oniplayer.data

import androidx.room.withTransaction

/** Version of the full-library reconcile. A pass that completes cleanly stores it; bump it to make existing installs run one more. */
const val DEDUPE_VERSION = 2

/** Where "the full reconcile completed" lives (SharedPreferences in the app, a field in tests). */
interface DedupeFlag {
    var version: Int
}

/** [moved]: gone rows folded into a file found in this scan; [merged]: into a row that was already in the library. */
data class ScanReport(
    val present: Int, val absent: Int, val unreadable: Int,
    val moved: Int, val merged: Int, val pruned: Int, val deferred: Int, val complete: Boolean,
)

/**
 * Keeps identity across rescans. A track that moved or was renamed keeps its row, its [Track.trackId], its
 * playlist entries (and their order), play count, favourite and last played; only the path columns change.
 * Every library row takes part: [reconcile] gets a verdict for each one, not just the rows under a scanned root.
 */
class LibraryReconciler(
    private val db: OniDb,
    private val hasher: FileHasher,
    private val flag: DedupeFlag,
    /** Called after a uri changed (old row, new uri) so side files keyed by uri (tag backups) can follow. */
    private val onUriChanged: (oldUri: String, newUri: String, newFileName: String) -> Unit = { _, _, _ -> },
) {
    private val hashes = HashMap<String, String?>()

    private fun hashOf(t: Track): String? {
        if (t.chunkHash.isNotEmpty()) return t.chunkHash
        return hashes.getOrPut(t.uri) { runCatching { hasher(t.uri, t.size) }.getOrNull() }
    }

    /**
     * [states] = a [RowClass] per library uri (rows without one count as PRESENT). ABSENT rows are matched to a live
     * row by fingerprint (stored hash, else size + duration + tags) and folded into it; the ones nobody claims are
     * pruned with their playlist entries and stats. UNREADABLE rows are kept. [fresh] = uris added by this scan, only
     * to tell a move from a merge in the report. The flag is stored only when nothing was left undecided.
     */
    suspend fun reconcile(states: Map<String, RowClass>, fresh: Set<String> = emptySet(), complete: Boolean = true): ScanReport {
        val rows = db.tracks().all()
        fun stateOf(t: Track) = states[t.uri]?.state ?: RowState.PRESENT
        val gone = rows.filter { stateOf(it) == RowState.ABSENT }
        val live = rows.filter { stateOf(it) == RowState.PRESENT }
        val unreadableRows = rows.count { stateOf(it) == RowState.UNREADABLE }
        val result = TrackMatcher.match(gone, live, fresh, ::hashOf)
        var moved = 0
        var merged = 0
        val changed = ArrayList<Triple<String, String, String>>()
        for ((foundUri, group) in result.pairs.groupBy { it.found.uri }) {
            val found = group.first().found
            val goneRows = group.map { it.gone }.sortedBy { it.uri }
            fold(goneRows, found)
            if (foundUri in fresh) { moved += 1; merged += goneRows.size - 1 } else merged += goneRows.size
            goneRows.forEach {
                changed += Triple(it.uri, foundUri, found.fileName)
                ScanLog.row(it.fileName, "state=ABSENT reason=" + states[it.uri]?.reason + " -> " + (if (foundUri in fresh) "moved" else "merged") + " to=" + found.fileName)
            }
        }
        val handled = result.pairs.map { it.gone.uri }.toSet()
        val deferred = result.blocked
        val pruneRows = gone.filter { it.uri !in handled && it.uri !in deferred }
        pruneRows.forEach { ScanLog.row(it.fileName, "state=ABSENT reason=" + states[it.uri]?.reason + " -> pruned") }
        deferred.forEach { u -> rows.firstOrNull { it.uri == u }?.let { ScanLog.row(it.fileName, "state=ABSENT -> kept: a candidate file could not be read") } }
        rows.filter { stateOf(it) == RowState.UNREADABLE }.forEach { ScanLog.row(it.fileName, "state=UNREADABLE reason=" + states[it.uri]?.reason + " -> kept") }
        db.withTransaction {
            pruneRows.map { it.uri }.chunked(500).forEach { db.tracks().delete(it) }
            db.playlists().pruneMissing()
            db.stats().pruneMissing()
            // Hashes computed for live rows while matching are kept, so a later move can be verified.
            live.forEach { t -> if (t.chunkHash.isEmpty()) hashes[t.uri]?.let { db.tracks().setHash(t.uri, it) } }
        }
        changed.forEach { (old, new, name) -> runCatching { onUriChanged(old, new, name) } }
        val done = complete && deferred.isEmpty() && unreadableRows == 0
        if (done) flag.version = DEDUPE_VERSION
        val report = ScanReport(live.size, gone.size, unreadableRows, moved, merged, pruneRows.size, deferred.size, done)
        ScanLog.info(
            "reconcile present=" + report.present + " absent=" + report.absent + " unreadable=" + report.unreadable +
                " moved=" + moved + " merged=" + merged + " pruned=" + report.pruned + " deferred=" + report.deferred +
                " complete=" + done + " flag=" + flag.version,
        )
        return report
    }

    /** Hashes up to [budget] live rows that have no stored hash, so a later move can be verified. */
    suspend fun backfillHashes(live: Set<String>, budget: Int = 400) {
        val dao = db.tracks()
        dao.all().asSequence().filter { it.uri in live && it.chunkHash.isEmpty() }.take(budget).forEach { t ->
            hashOf(t)?.let { dao.setHash(t.uri, it) }
        }
    }

    /** Folds [goneRows] into the live row [found]: id, playlists, stats. One transaction. */
    private suspend fun fold(goneRows: List<Track>, found: Track) {
        db.withTransaction {
            val goneUris = goneRows.map { it.uri }
            val stats = db.stats()
            val merge = mergeStats(found.uri, stats.getAll(goneUris + found.uri))
            db.tracks().delete(goneUris)
            db.tracks().setTrackId(found.uri, goneRows.first().trackId)
            val hash = hashOf(found)
            if (found.chunkHash.isEmpty() && hash != null) db.tracks().setHash(found.uri, hash)
            foldPlaylists(goneUris, found.uri)
            stats.deleteAll(goneUris + found.uri)
            if (merge != null) stats.put(merge)
        }
    }

    /**
     * Every playlist entry of a [goneUris] track now points at [survivor]. A playlist that would hold the
     * survivor more than once because of the fold keeps one entry, at the earliest position; positions are
     * renumbered 0..n-1 in the playlists that changed.
     */
    private suspend fun foldPlaylists(goneUris: List<String>, survivor: String) {
        val dao = db.playlists()
        val goneSet = goneUris.toSet()
        val items = dao.itemsFor(goneUris + survivor)
        for ((playlistId, entries) in items.groupBy { it.playlistId }) {
            if (entries.none { it.trackUri in goneSet }) continue
            val sorted = entries.sortedWith(compareBy({ it.position }, { it.id }))
            val keep = sorted.first()
            if (keep.trackUri != survivor) dao.repointItem(keep.id, survivor)
            val drop = sorted.drop(1).map { it.id }
            if (drop.isNotEmpty()) dao.deleteItems(drop)
            dao.items(playlistId).forEachIndexed { i, item -> if (item.position != i) dao.setPosition(item.id, i) }
            dao.touch(playlistId)
        }
    }

    /** Plays add up, last played is the latest, favourite if either was, and the oldest known added date wins (0 = unknown stays 0). */
    internal fun mergeStats(uri: String, rows: List<TrackStats>): TrackStats? {
        if (rows.isEmpty()) return null
        return TrackStats(
            uri = uri,
            playCount = rows.sumOf { it.playCount },
            lastPlayedAt = rows.maxOf { it.lastPlayedAt },
            addedAt = if (rows.any { it.addedAt == 0L }) 0L else rows.minOf { it.addedAt },
            favourite = rows.any { it.favourite },
        )
    }
}

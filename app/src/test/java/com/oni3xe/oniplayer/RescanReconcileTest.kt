package com.oni3xe.oniplayer

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.DEDUPE_VERSION
import com.oni3xe.oniplayer.data.DedupeFlag
import com.oni3xe.oniplayer.data.FileHasher
import com.oni3xe.oniplayer.data.LibraryReconciler
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.RowClass
import com.oni3xe.oniplayer.data.RowClassifier
import com.oni3xe.oniplayer.data.RowClassifier.Probe
import com.oni3xe.oniplayer.data.RowState
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.data.TrackStats
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Rescan identity: classify every row, fold absent rows into their moved copy, prune the rest, keep unreadable ones. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class RescanReconcileTest {
    private lateinit var db: OniDb
    private val flag = object : DedupeFlag { override var version = 0 }
    private val absent = HashSet<String>()
    private val transient = HashSet<String>()
    private val fresh = HashSet<String>()
    private val unreadable = HashSet<String>()
    private val hashes = HashMap<String, String>()
    private val hasher: FileHasher = { uri, _ -> if (uri in unreadable) null else hashes[uri] }
    private val moved = ArrayList<Pair<String, String>>()
    private lateinit var rec: LibraryReconciler

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OniDb::class.java).allowMainThreadQueries().build()
        rec = LibraryReconciler(db, hasher, flag) { old, new, _ -> moved += old to new }
    }

    @After fun close() = db.close()

    private fun t(
        uri: String, title: String = "Song", hash: String = "", id: String = "id-" + uri,
        size: Long = 5_000, ms: Long = 200_000, artist: String = "Artist", album: String = "Album", no: Int = 1,
    ): Track {
        val name = uri.substringAfterLast('/')
        return Track(
            uri = uri, title = title, artist = artist, album = album, albumArtist = "", trackNo = no, discNo = 0, durationMs = ms,
            folder = uri.substringBeforeLast('/').substringAfter("//"), fileName = name, size = size, modified = 1, trackId = id, chunkHash = hash,
        )
    }

    private fun seed(vararg tracks: Track) = runBlocking { db.tracks().upsert(tracks.toList()) }

    private fun playlist(name: String, vararg uris: String): Long = runBlocking {
        val id = db.playlists().insert(Playlist(name = name))
        db.playlists().add(id, uris.toList())
        id
    }

    private fun entries(id: Long) = runBlocking { db.playlists().items(id).map { it.trackUri } }
    private fun positions(id: Long) = runBlocking { db.playlists().items(id).map { it.position } }
    private fun uris() = runBlocking { db.tracks().all().map { it.uri }.toSet() }
    private fun stats(uri: String) = runBlocking { db.stats().get(uri) }

    private fun states(): Map<String, RowClass> = runBlocking { db.tracks().all() }.associate {
        it.uri to when (it.uri) {
            in absent -> RowClass(RowState.ABSENT, "test")
            in transient -> RowClass(RowState.UNREADABLE, "io-error")
            else -> RowClass(RowState.PRESENT, "listed")
        }
    }

    private fun reconcile(complete: Boolean = true) = runBlocking { rec.reconcile(states(), fresh, complete) }

    private fun isAbsent(vararg tracks: Track) { absent += tracks.map { it.uri } }

    @Test fun moveKeepsRowIdPlaylistsAndPlays() {
        val old = t("content://a/Old/song.flac", hash = "H1", id = "keep-me")
        val found = t("content://a/New/Deep/song.flac", hash = "H1")
        seed(old, found)
        runBlocking { db.stats().put(TrackStats(old.uri, playCount = 7, lastPlayedAt = 900, addedAt = 100, favourite = true)) }
        val pl = playlist("p", old.uri)
        isAbsent(old); fresh += found.uri
        val out = reconcile()
        assertEquals(1, out.moved)
        assertEquals(0, out.pruned)
        val row = runBlocking { db.tracks().all() }.single()
        assertEquals(found.uri, row.uri)
        assertEquals("keep-me", row.trackId)
        assertEquals("song.flac", row.fileName)
        assertEquals(listOf(found.uri), entries(pl))
        assertEquals(TrackStats(found.uri, 7, 900, 100, true), stats(found.uri))
        assertNull(stats(old.uri))
        assertEquals(listOf(old.uri to found.uri), moved)
        assertEquals(DEDUPE_VERSION, flag.version)
    }

    @Test fun renameIsTheSameTrack() {
        val old = t("content://a/Rock/01 intro.flac", hash = "H2", id = "r1")
        val found = t("content://a/Rock/01 - Intro (remaster).flac", hash = "H2")
        seed(old, found); isAbsent(old); fresh += found.uri
        assertEquals(1, reconcile().moved)
        val row = runBlocking { db.tracks().all() }.single()
        assertEquals("r1", row.trackId)
        assertEquals("01 - Intro (remaster).flac", row.fileName)
    }

    @Test fun moveWithPlaylistsKeepsEntriesAndOrder() {
        val a = t("content://a/x/a.flac", "A", "HA", no = 1)
        val b = t("content://a/x/b.flac", "B", "HB", no = 2)
        val c = t("content://a/x/c.flac", "C", "HC", no = 3)
        val b2 = t("content://a/moved/b.flac", "B", "HB", no = 2)
        seed(a, b, c, b2)
        val p1 = playlist("one", a.uri, b.uri, c.uri)
        val p2 = playlist("two", c.uri, b.uri)
        isAbsent(b); fresh += b2.uri
        assertEquals(1, reconcile().moved)
        assertEquals(listOf(a.uri, b2.uri, c.uri), entries(p1))
        assertEquals(listOf(0, 1, 2), positions(p1))
        assertEquals(listOf(c.uri, b2.uri), entries(p2))
    }

    @Test fun trueDeleteIsPrunedWithPlaylistAndStatsCleanup() {
        val gone = t("content://a/x/gone.flac", "Gone", "HG")
        val keep = t("content://a/x/keep.flac", "Keep", "HK")
        val other = t("content://a/x/other.flac", "Other", "HO")
        seed(gone, keep, other)
        runBlocking { db.stats().put(TrackStats(gone.uri, playCount = 3)) }
        val pl = playlist("p", gone.uri, keep.uri)
        isAbsent(gone); fresh += other.uri
        val out = reconcile()
        assertEquals(0, out.moved)
        assertEquals(1, out.pruned)
        assertEquals(setOf(keep.uri, other.uri), uris())
        assertEquals(listOf(keep.uri), entries(pl))
        assertNull(stats(gone.uri))
        assertEquals(DEDUPE_VERSION, flag.version)
    }

    @Test fun sameSizeAndTagsButDifferentAudioIsNotAMoveAndTheDeadRowIsPruned() {
        val old = t("content://a/x/s.flac", hash = "HOLD")
        val other = t("content://a/y/s.flac", hash = "HNEW")
        seed(old, other); isAbsent(old); fresh += other.uri
        val out = reconcile()
        assertEquals(0, out.moved)
        assertEquals(1, out.pruned)
        assertEquals(setOf(other.uri), uris())
    }

    @Test fun anUnreadableCandidateBlocksOnlyTheRowItCouldHaveReplaced() {
        val blockedOld = t("content://a/x/s.flac", "S", hash = "H9")
        val blockedNew = t("content://a/y/s.flac", "S", hash = "")
        val movedOld = t("content://a/x/m.flac", "M", hash = "HM", no = 2)
        val movedNew = t("content://a/y/m.flac", "M", hash = "HM", no = 2)
        val dead = t("content://a/x/dead.flac", "Dead", hash = "HD", no = 3)
        seed(blockedOld, blockedNew, movedOld, movedNew, dead)
        val pl = playlist("p", blockedOld.uri, dead.uri)
        unreadable += blockedNew.uri
        isAbsent(blockedOld, movedOld, dead); fresh += listOf(blockedNew.uri, movedNew.uri)
        val out = reconcile()
        assertEquals(1, out.moved)
        assertEquals(1, out.pruned)
        assertEquals(1, out.deferred)
        assertEquals(setOf(blockedOld.uri, blockedNew.uri, movedNew.uri), uris())
        assertEquals(listOf(blockedOld.uri), entries(pl))
        assertEquals(0, flag.version) // undecided row left: not complete
        // readable now: the next scan decides it
        unreadable.clear(); hashes[blockedNew.uri] = "H9"
        val again = reconcile()
        assertEquals(1, again.moved + again.merged)
        assertEquals(setOf(blockedNew.uri, movedNew.uri), uris())
        assertEquals(DEDUPE_VERSION, flag.version)
    }

    @Test fun rowWithoutHashMatchesBySizeDurationAndTagsAndKeepsItsPlaylist() {
        val old = t("content://a/x/s.flac", "Song", hash = "", id = "legacy")
        val found = t("content://a/y/s.flac", "Song", hash = "")
        seed(old, found)
        val pl = playlist("p", old.uri)
        unreadable += found.uri // even a file we cannot read is a fine weak match: no read is needed
        isAbsent(old); fresh += found.uri
        val out = reconcile()
        assertEquals(1, out.moved)
        val row = runBlocking { db.tracks().all() }.single()
        assertEquals("legacy", row.trackId)
        assertEquals(found.uri, row.uri)
        assertEquals(listOf(found.uri), entries(pl))
    }

    @Test fun weakMatchNeedsSameSizeDurationAndTags() {
        val old = t("content://a/x/s.flac", "Song", size = 5_000)
        val bigger = t("content://a/y/s.flac", "Song", size = 6_000)
        val longer = t("content://a/y/l.flac", "Song", ms = 300_000)
        val retitled = t("content://a/y/r.flac", "Other")
        seed(old, bigger, longer, retitled); isAbsent(old); fresh += listOf(bigger.uri, longer.uri, retitled.uri)
        val out = reconcile()
        assertEquals(0, out.moved)
        assertEquals(1, out.pruned)
    }

    @Test fun ambiguousWeakMatchesAreNeverAssignedTwice() {
        val g1 = t("content://a/o1/s.flac", hash = "", id = "g1")
        val g2 = t("content://a/o2/s.flac", hash = "", id = "g2")
        val f = t("content://a/new/s.flac", hash = "")
        seed(g1, g2, f); isAbsent(g1, g2); fresh += f.uri
        val out = reconcile()
        assertEquals(1, out.moved)
        assertEquals(1, out.pruned)
        val row = runBlocking { db.tracks().all() }.single()
        assertEquals(f.uri, row.uri)
        assertEquals("g1", row.trackId) // deterministic: uri order
    }

    @Test fun identicalCopiesPairDeterministicallyAndNeverMerge() {
        val g1 = t("content://a/old1/same.flac", hash = "HS", id = "g1")
        val g2 = t("content://a/old2/same.flac", hash = "HS", id = "g2")
        val f1 = t("content://a/new1/same.flac", hash = "HS")
        val f2 = t("content://a/new2/same.flac", hash = "HS")
        seed(g1, g2, f1, f2)
        val p = playlist("p", g1.uri, g2.uri)
        isAbsent(g1, g2); fresh += listOf(f1.uri, f2.uri)
        assertEquals(2, reconcile().moved)
        assertEquals(setOf(f1.uri, f2.uri), uris())
        val rows = runBlocking { db.tracks().all() }.associateBy { it.uri }
        assertEquals("g1", rows.getValue(f1.uri).trackId)
        assertEquals("g2", rows.getValue(f2.uri).trackId)
        assertEquals(listOf(f1.uri, f2.uri), entries(p))
    }

    @Test fun anExistingCopyIsNeverTouchedByAMove() {
        val keep = t("content://a/keep/same.flac", hash = "HS", id = "stay")
        val gone = t("content://a/old/same.flac", hash = "HS", id = "went")
        val found = t("content://a/new/same.flac", hash = "HS")
        seed(keep, gone, found); isAbsent(gone); fresh += found.uri
        reconcile()
        val rows = runBlocking { db.tracks().all() }.associateBy { it.uri }
        assertEquals(setOf(keep.uri, found.uri), rows.keys)
        assertEquals("stay", rows.getValue(keep.uri).trackId)
        assertEquals("went", rows.getValue(found.uri).trackId)
    }

    @Test fun absentDuplicateMergesIntoItsLiveTwin() {
        val live = t("content://a/new/song.flac", "Song", "HD", id = "live")
        val dead = t("content://a/old/song.flac", "Song", "HD", id = "dead")
        val other = t("content://a/new/other.flac", "Other", "HO", no = 2)
        seed(live, dead, other)
        runBlocking {
            db.stats().put(TrackStats(dead.uri, playCount = 5, lastPlayedAt = 500, addedAt = 100, favourite = true))
            db.stats().put(TrackStats(live.uri, playCount = 2, lastPlayedAt = 800, addedAt = 400, favourite = false))
        }
        val both = playlist("both", dead.uri, other.uri, live.uri) // would get the survivor twice
        val onlyDead = playlist("dead", other.uri, dead.uri)
        val onlyLive = playlist("live", live.uri, other.uri)
        isAbsent(dead)
        val out = reconcile()
        assertEquals(1, out.merged)
        assertEquals(0, out.moved)
        assertEquals(setOf(live.uri, other.uri), uris())
        assertEquals(listOf(live.uri, other.uri), entries(both))
        assertEquals(listOf(0, 1), positions(both))
        assertEquals(listOf(other.uri, live.uri), entries(onlyDead))
        assertEquals(listOf(live.uri, other.uri), entries(onlyLive))
        assertEquals(TrackStats(live.uri, playCount = 7, lastPlayedAt = 800, addedAt = 100, favourite = true), stats(live.uri))
        assertNull(stats(dead.uri))
        assertEquals("dead", runBlocking { db.tracks().byUris(listOf(live.uri)) }.single().trackId)
    }

    @Test fun twoDeadCopiesFoldIntoOneLiveTrackWithoutDoubleEntries() {
        val live = t("content://a/new/s.flac", hash = "HS", id = "live")
        val d1 = t("content://a/o1/s.flac", hash = "HS", id = "d1")
        val d2 = t("content://a/o2/s.flac", hash = "HS", id = "d2")
        seed(live, d1, d2)
        val p = playlist("p", d1.uri, d2.uri)
        isAbsent(d1, d2)
        reconcile()
        assertEquals(setOf(live.uri), uris())
        assertEquals(listOf(live.uri), entries(p))
    }

    @Test fun rowsUnderARootThatIsNoLongerGrantedMatchTheCopiesUnderTheNewRootOrArePruned() {
        val oldA = t("content://old/tree/document/Music/a.flac", "A", "HA", id = "ida", no = 1)
        val oldB = t("content://old/tree/document/Music/b.flac", "B", "HB", id = "idb", no = 2)
        val oldC = t("content://old/tree/document/Music/c.flac", "C", "", id = "idc", no = 3) // no hash: weak match
        val newA = t("content://new/tree/document/Lib/a.flac", "A", "HA", no = 1)
        val newC = t("content://new/tree/document/Lib/c.flac", "C", "", no = 3)
        seed(oldA, oldB, oldC, newA, newC)
        val pl = playlist("p", oldA.uri, oldB.uri, oldC.uri)
        // the scan walked the new root only; the old tree answers SecurityException for every row
        val rows = runBlocking { db.tracks().all() }
        val cls = RowClassifier.classify(rows, setOf(newA.uri, newC.uri), "content://new/tree/document/", emptySet()) { Probe.DENIED }
        assertEquals(RowState.ABSENT, cls.getValue(oldA.uri).state)
        assertEquals("denied", cls.getValue(oldA.uri).reason)
        assertEquals(RowState.PRESENT, cls.getValue(newA.uri).state)
        val out = runBlocking { rec.reconcile(cls, setOf(newA.uri, newC.uri)) }
        assertEquals(2, out.moved)
        assertEquals(1, out.pruned)
        assertEquals(setOf(newA.uri, newC.uri), uris())
        assertEquals(listOf(newA.uri, newC.uri), entries(pl))
        val ids = runBlocking { db.tracks().all() }.associate { it.uri to it.trackId }
        assertEquals("ida", ids[newA.uri]); assertEquals("idc", ids[newC.uri])
        assertEquals(DEDUPE_VERSION, flag.version)
    }

    @Test fun missingFileIsAbsentButAnIoErrorIsOnlyTransient() {
        val missing = t("content://a/tree/document/o/m.flac", "M")
        val denied = t("content://b/tree/document/o/d.flac", "D")
        val bad = t("content://c/tree/document/o/b.flac", "B")
        val io = t("content://d/tree/document/o/i.flac", "I")
        val there = t("content://e/tree/document/o/t.flac", "T")
        val probes = mapOf(missing.uri to Probe.NOT_FOUND, denied.uri to Probe.DENIED, bad.uri to Probe.BAD_URI, io.uri to Probe.IO_ERROR, there.uri to Probe.EXISTS)
        val cls = RowClassifier.classify(listOf(missing, denied, bad, io, there), emptySet(), null, emptySet()) { probes.getValue(it) }
        assertEquals(RowState.ABSENT, cls.getValue(missing.uri).state)
        assertEquals("not-found", cls.getValue(missing.uri).reason)
        assertEquals(RowState.ABSENT, cls.getValue(denied.uri).state)
        assertEquals(RowState.ABSENT, cls.getValue(bad.uri).state)
        assertEquals(RowState.UNREADABLE, cls.getValue(io.uri).state)
        assertEquals(RowState.PRESENT, cls.getValue(there.uri).state)
    }

    @Test fun rowsInWalkedRootAreAbsentWhenNotListedAndTransientWhenTheirFolderCouldNotBeListed() {
        val listed = t("content://a/tree/document/Music/ok/a.flac", "A")
        val gone = t("content://a/tree/document/Music/ok/gone.flac", "G")
        val locked = t("content://a/tree/document/Music/locked/x.flac", "X")
        val rows = listOf(listed, gone, locked)
        val cls = RowClassifier.classify(rows, setOf(listed.uri), "content://a/tree/document/", setOf("a/tree/document/Music/locked")) { error("no probe inside the walked root") }
        assertEquals(RowState.PRESENT, cls.getValue(listed.uri).state)
        assertEquals(RowState.ABSENT, cls.getValue(gone.uri).state)
        assertEquals(RowState.UNREADABLE, cls.getValue(locked.uri).state)
    }

    @Test fun aTransientRowIsKeptAndNeverBlocksTheOthers() {
        val flaky = t("content://a/x/flaky.flac", "Flaky", hash = "HF")
        val gone = t("content://a/x/gone.flac", "Gone", hash = "HG")
        val a = t("content://a/x/a.flac", "A", hash = "HA", no = 2)
        seed(flaky, gone, a)
        val pl = playlist("p", flaky.uri, gone.uri)
        transient += flaky.uri; isAbsent(gone)
        val out = reconcile()
        assertEquals(1, out.unreadable)
        assertEquals(1, out.pruned)
        assertEquals(setOf(flaky.uri, a.uri), uris())
        assertEquals(listOf(flaky.uri), entries(pl))
        assertEquals(0, flag.version) // not complete yet
    }

    @Test fun flagIsNotSetWhenTheWalkWasIncompleteOrTheReconcileAborts() {
        val a = t("content://a/x/a.flac", hash = "HA")
        seed(a)
        assertEquals(false, reconcile(complete = false).complete)
        assertEquals(0, flag.version)
        val states = states()
        db.close()
        var failed = false
        try { runBlocking { rec.reconcile(states) } } catch (_: Throwable) { failed = true }
        assertTrue(failed)
        assertEquals(0, flag.version)
    }

    @Test fun anInstallWhoseFlagWasAlreadySetByTheOldBuildRunsAgain() {
        flag.version = 1
        val stale = t("content://a/old/gone.flac", "Gone", hash = "HG")
        val live = t("content://a/new/live.flac", "Live", hash = "HL", no = 2)
        seed(stale, live); isAbsent(stale)
        val out = reconcile()
        assertEquals(1, out.pruned)
        assertEquals(setOf(live.uri), uris())
        assertEquals(DEDUPE_VERSION, flag.version)
        assertTrue(DEDUPE_VERSION > 1)
    }

    @Test fun matchedLiveRowsGetTheirHashStored() {
        val old = t("content://a/x/s.flac", hash = "H1")
        val found = t("content://a/y/s.flac", hash = "")
        hashes[found.uri] = "H1"
        seed(old, found); isAbsent(old); fresh += found.uri
        reconcile()
        assertEquals("H1", runBlocking { db.tracks().all() }.single().chunkHash)
    }

    @Test fun backfillStoresHashesForPresentRows() {
        val a = t("content://a/x/a.flac", hash = "")
        seed(a)
        hashes[a.uri] = "HB"
        runBlocking { rec.backfillHashes(setOf(a.uri)) }
        assertEquals("HB", runBlocking { db.tracks().all() }.single().chunkHash)
    }
}

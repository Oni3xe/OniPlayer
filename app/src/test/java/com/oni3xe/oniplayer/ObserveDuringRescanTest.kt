package com.oni3xe.oniplayer

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.Track
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The library list is observed while a big rescan writes: batches of upserts, moves (delete + rewrite) and prunes.
 * The list must never throw (a CursorWindow refill that crosses a concurrent delete used to), and the last
 * emission must equal the table.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class ObserveDuringRescanTest {
    private lateinit var db: OniDb

    @Before fun open() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase("observe-test.db")
        db = Room.databaseBuilder(ctx, OniDb::class.java, "observe-test.db").allowMainThreadQueries().build()
    }

    @After fun close() { db.close() }

    private fun track(i: Int, root: String = "old") = Track(
        uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2F" + root + "%2FAlbum%20" + (i / 12) + "%2F" + "x".repeat(420) + "-" + i + ".flac",
        title = "Title " + i + " " + "t".repeat(60), artist = "Artist " + (i % 40), album = "Album " + (i / 12), albumArtist = "", trackNo = i % 12, discNo = 1,
        durationMs = 200_000L + i, folder = "Music/" + root + "/Album " + (i / 12) + "/" + "f".repeat(200), fileName = "x".repeat(420) + "-" + i + ".flac",
        size = 5_000L + i, modified = 1, chunkHash = "H" + i,
    )

    @Test fun observingWhileALargeRescanWritesNeverThrowsAndEndsConsistent() = runBlocking {
        val n = 3_000
        val old = (0 until n).map { track(it) }
        db.tracks().upsert(old)
        val errors = AtomicInteger()
        val emissions = AtomicInteger()
        var last: List<Track> = emptyList()
        val job = db.tracks().observe()
            .onEach { last = it; emissions.incrementAndGet() }
            .catch { errors.incrementAndGet(); throw it }
            .launchIn(kotlinx.coroutines.CoroutineScope(Dispatchers.Default))
        // scan: new copies in batches of 100, then every old row moved (deleted) in transactions, then a prune
        val fresh = (0 until n).map { track(it, "new") }
        withContext(Dispatchers.IO) {
            fresh.chunked(100).forEach { db.tracks().upsert(it) }
            old.take(2_000).chunked(100).forEach { chunk -> db.withTransaction { db.tracks().delete(chunk.map { it.uri }) } }
            db.withTransaction { db.tracks().delete(old.drop(2_000).map { it.uri }) }
        }
        withTimeout(60_000) { while (last.size != n) kotlinx.coroutines.delay(50) }
        job.cancel()
        assertEquals(0, errors.get())
        assertEquals(fresh.map { it.uri }.toSet(), last.map { it.uri }.toSet())
        assertEquals(n, db.tracks().all().size)
        assertTrue(emissions.get() >= 1)
    }

    @Test fun aSingleRowTrackIsWellUnderTheWindowSize() {
        val row = track(1)
        assertTrue(row.uri.length + row.folder.length + row.title.length + row.fileName.length < 4_000)
    }
}

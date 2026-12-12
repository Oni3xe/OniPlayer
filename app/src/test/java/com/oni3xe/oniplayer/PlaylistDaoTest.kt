package com.oni3xe.oniplayer

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.Playlist
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class PlaylistDaoTest {
    private lateinit var db: OniDb

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OniDb::class.java).allowMainThreadQueries().build()
        runBlocking { db.tracks().upsert(FAKE_TRACKS) }
    }

    @After
    fun close() = db.close()

    private val uris = FAKE_TRACKS.map { it.uri }

    @Test
    fun crudReorderRemove() = runBlocking {
        val dao = db.playlists()
        val id = dao.insert(Playlist(name = "Night drive"))
        dao.add(id, uris.take(3))
        dao.add(id, listOf(uris[5]))
        assertEquals(listOf(uris[0], uris[1], uris[2], uris[5]), dao.items(id).map { it.trackUri })

        dao.move(id, 0, 2)
        assertEquals(listOf(uris[1], uris[2], uris[0], uris[5]), dao.items(id).map { it.trackUri })
        assertEquals(listOf(0, 1, 2, 3), dao.items(id).map { it.position })

        dao.remove(id, dao.items(id)[1].id)
        assertEquals(listOf(uris[1], uris[0], uris[5]), dao.items(id).map { it.trackUri })
        assertEquals(listOf(0, 1, 2), dao.items(id).map { it.position })

        dao.rename(id, "Afterlife")
        assertEquals(listOf("Afterlife"), dao.observe().first().map { it.name })

        dao.delete(id)
        assertTrue(dao.all().isEmpty())
        assertTrue(dao.observeItems().first().isEmpty())
    }

    @Test
    fun rescanPrunesMissingTracks() = runBlocking {
        val dao = db.playlists()
        val id = dao.insert(Playlist(name = "x"))
        dao.add(id, uris.take(2))
        db.tracks().delete(listOf(uris[0]))
        dao.pruneMissing()
        assertEquals(listOf(uris[1]), dao.items(id).map { it.trackUri })
    }

    @Test
    fun playlistsSortByName() = runBlocking {
        val dao = db.playlists()
        dao.insert(Playlist(name = "beta"))
        dao.insert(Playlist(name = "Alpha"))
        assertEquals(listOf("Alpha", "beta"), dao.all().map { it.name })
    }
}

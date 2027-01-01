package com.oni3xe.oniplayer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.EqCurve
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistImages
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Playlist long-press actions: rename / delete rules, append to another playlist, v3 -> v4 migration, image cleanup. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class PlaylistFeaturesTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun db() = Room.inMemoryDatabaseBuilder(ctx, OniDb::class.java).allowMainThreadQueries().build()

    @Test fun renameRules() {
        val taken = listOf("Night drive", "Focus")
        assertNotNull(EqCurve.nameError("", taken))
        assertNotNull(EqCurve.nameError("  ", taken))
        assertNotNull(EqCurve.nameError("FOCUS", taken))
        assertNotNull(EqCurve.nameError("a".repeat(25), taken))
        assertNull(EqCurve.nameError("Road trip", taken))
        assertNull(EqCurve.nameError("focus", taken, self = "Focus"))
    }

    @Test fun deleteRemovesThePlaylistItsItemsAndItsImageFiles() = runBlocking {
        val db = db()
        val id = db.playlists().insert(Playlist(name = "Doomed"))
        db.playlists().add(id, listOf("content://a/1", "content://a/2"))
        val custom = File(PlaylistImages.dir(ctx), "playlist-" + id + "-1.jpg").apply { writeBytes(byteArrayOf(1)) }
        val legacy = File(PlaylistImages.dir(ctx), id.toString()).apply { writeBytes(byteArrayOf(1)) }
        db.playlists().setCover(id, Playlist.COVER_IMAGE, custom.path)
        val stored = db.playlists().byId(id)!!
        assertEquals(custom.path, stored.coverPath)
        db.playlists().delete(id)
        PlaylistImages.deleteFor(ctx, id, stored.coverPath)
        assertTrue(db.playlists().all().isEmpty())
        assertTrue(db.playlists().items(id).isEmpty())
        assertFalse(custom.exists())
        assertFalse(legacy.exists())
        db.close()
    }

    @Test fun appendAddsOnlyTracksTheTargetDoesNotHaveAndKeepsOrder() = runBlocking {
        val db = db()
        val dao = db.playlists()
        val from = dao.insert(Playlist(name = "From"))
        val to = dao.insert(Playlist(name = "To"))
        dao.add(from, listOf("u1", "u2", "u3", "u2"))
        dao.add(to, listOf("u0", "u2"))
        // same rule as OniViewModel.appendPlaylistTo
        val src = dao.items(from).sortedBy { it.position }.map { it.trackUri }
        val have = dao.items(to).map { it.trackUri }.toSet()
        val add = src.distinct().filter { it !in have }
        dao.add(to, add)
        assertEquals(listOf("u0", "u2", "u1", "u3"), dao.items(to).map { it.trackUri })
        assertEquals(listOf(0, 1, 2, 3), dao.items(to).map { it.position })
        assertEquals(4, dao.items(from).size)
        db.close()
    }

    @Test fun migration3To4KeepsPlaylistsAndAddsAnEmptyCoverPath() {
        val file = ctx.getDatabasePath("mig-v3.db")
        file.parentFile?.mkdirs()
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v3 ->
            v3.execSQL("CREATE TABLE IF NOT EXISTS `tracks` (`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `albumArtist` TEXT NOT NULL, `trackNo` INTEGER NOT NULL, `discNo` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `folder` TEXT NOT NULL, `fileName` TEXT NOT NULL, `size` INTEGER NOT NULL, `modified` INTEGER NOT NULL, `trackId` TEXT NOT NULL, `chunkHash` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`uri`))")
            v3.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_folder` ON `tracks` (`folder`)")
            v3.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tracks_trackId` ON `tracks` (`trackId`)")
            v3.execSQL("CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `note` TEXT NOT NULL DEFAULT '', `editedAt` INTEGER NOT NULL DEFAULT 0, `pinned` INTEGER NOT NULL DEFAULT 0, `cover` INTEGER NOT NULL DEFAULT 0)")
            v3.execSQL("CREATE TABLE IF NOT EXISTS `playlist_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `trackUri` TEXT NOT NULL, `position` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v3.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
            v3.execSQL("CREATE TABLE IF NOT EXISTS `track_stats` (`uri` TEXT NOT NULL, `playCount` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `favourite` INTEGER NOT NULL, PRIMARY KEY(`uri`))")
            v3.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            v3.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '823a081f27bac7b5b37a404ef145e2c3')")
            v3.execSQL("INSERT INTO playlists (name, note, pinned, cover) VALUES ('Old', 'note', 1, 2)")
            v3.execSQL("INSERT INTO playlist_items (playlistId, trackUri, position) VALUES (1, 'content://a/1', 0)")
            v3.version = 3
        }
        val db = Room.databaseBuilder(ctx, OniDb::class.java, "mig-v3.db").allowMainThreadQueries()
            .addMigrations(com.oni3xe.oniplayer.data.MIGRATION_2_3, com.oni3xe.oniplayer.data.MIGRATION_3_4, com.oni3xe.oniplayer.data.MIGRATION_4_5).build()
        try {
            val p = runBlocking { db.playlists().all() }.single()
            assertEquals("Old", p.name)
            assertEquals("note", p.note)
            assertTrue(p.pinned)
            assertEquals(2, p.cover)
            assertEquals("", p.coverPath)
            assertEquals(1, runBlocking { db.playlists().items(p.id) }.size)
            runBlocking { db.playlists().setCover(p.id, Playlist.COVER_IMAGE, "/x/y.jpg") }
            assertEquals("/x/y.jpg", runBlocking { db.playlists().byId(p.id) }!!.coverPath)
        } finally {
            db.close()
        }
    }
}

package com.oni3xe.oniplayer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.OniDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** v2 -> v3 keeps every row and gives each track its own stable id. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class DbMigrationTest {
    @Test fun v2LibraryGetsIdsAndKeepsEverything() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        v2File(ctx, "mig-v2.db", 3)
        val db = Room.databaseBuilder(ctx, OniDb::class.java, "mig-v2.db").allowMainThreadQueries().addMigrations(com.oni3xe.oniplayer.data.MIGRATION_2_3, com.oni3xe.oniplayer.data.MIGRATION_3_4, com.oni3xe.oniplayer.data.MIGRATION_4_5).build()
        try {
            val tracks = runBlocking { db.tracks().all() }
            assertEquals(3, tracks.size)
            assertEquals(3, tracks.map { it.trackId }.toSet().size)
            assertTrue(tracks.all { it.trackId.length == 32 && it.chunkHash.isEmpty() })
            assertEquals(listOf("content://t/2.flac"), runBlocking { db.playlists().all().flatMap { db.playlists().items(it.id) } }.map { it.trackUri })
            assertEquals(4, runBlocking { db.stats().get("content://t/2.flac") }?.playCount)
        } finally {
            db.close()
        }
    }

    /** A big old library migrates with no NULL (or empty id) in any NOT NULL column, and reads back whole. */
    @Test fun noRowEndsUpWithNullInANonNullColumn() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        v2File(ctx, "mig-big.db", 2_500)
        val db = Room.databaseBuilder(ctx, OniDb::class.java, "mig-big.db").allowMainThreadQueries().addMigrations(com.oni3xe.oniplayer.data.MIGRATION_2_3, com.oni3xe.oniplayer.data.MIGRATION_3_4, com.oni3xe.oniplayer.data.MIGRATION_4_5).build()
        try {
            assertEquals(2_500, runBlocking { db.tracks().all() }.size)
            val sql = db.openHelper.writableDatabase
            val notNull = ArrayList<String>()
            sql.query("PRAGMA table_info(tracks)").use { c -> while (c.moveToNext()) if (c.getInt(3) == 1) notNull += c.getString(1) }
            assertTrue(notNull.containsAll(listOf("uri", "trackId", "chunkHash", "title", "folder", "size", "genre", "year", "composer")))
            val where = notNull.joinToString(" OR ") { it + " IS NULL" }
            sql.query("SELECT COUNT(*) FROM tracks WHERE " + where + " OR trackId = ''").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
            sql.query("SELECT COUNT(DISTINCT trackId) FROM tracks").use { c -> c.moveToFirst(); assertEquals(2_500, c.getInt(0)) }
            sql.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        } finally {
            db.close()
        }
    }

    private fun v2File(ctx: Context, name: String, rows: Int) {
        val file = ctx.getDatabasePath(name)
        file.parentFile?.mkdirs()
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v2 ->
            v2.execSQL("CREATE TABLE IF NOT EXISTS `tracks` (`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `albumArtist` TEXT NOT NULL, `trackNo` INTEGER NOT NULL, `discNo` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `folder` TEXT NOT NULL, `fileName` TEXT NOT NULL, `size` INTEGER NOT NULL, `modified` INTEGER NOT NULL, PRIMARY KEY(`uri`))")
            v2.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_folder` ON `tracks` (`folder`)")
            v2.execSQL("CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `note` TEXT NOT NULL DEFAULT '', `editedAt` INTEGER NOT NULL DEFAULT 0, `pinned` INTEGER NOT NULL DEFAULT 0, `cover` INTEGER NOT NULL DEFAULT 0)")
            v2.execSQL("CREATE TABLE IF NOT EXISTS `playlist_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `trackUri` TEXT NOT NULL, `position` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v2.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
            v2.execSQL("CREATE TABLE IF NOT EXISTS `track_stats` (`uri` TEXT NOT NULL, `playCount` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `favourite` INTEGER NOT NULL, PRIMARY KEY(`uri`))")
            v2.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            v2.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'bbc187eb4dfbb470773f7faacd034178')")
            v2.beginTransaction()
            for (i in 1..rows) v2.execSQL("INSERT INTO tracks VALUES ('content://t/$i.flac','T$i','A','Al','',$i,0,1000,'f','$i.flac',10,1)")
            v2.setTransactionSuccessful()
            v2.endTransaction()
            v2.execSQL("INSERT INTO playlists (name) VALUES ('p')")
            v2.execSQL("INSERT INTO playlist_items (playlistId, trackUri, position) VALUES (1,'content://t/2.flac',0)")
            v2.execSQL("INSERT INTO track_stats VALUES ('content://t/2.flac',4,9,3,1)")
            v2.version = 2
        }
    }
}

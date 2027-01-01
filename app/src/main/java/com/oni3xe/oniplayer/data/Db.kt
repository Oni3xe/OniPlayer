package com.oni3xe.oniplayer.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * One indexed audio file. [uri] is the SAF document URI (it changes when the file moves; the rescan then
 * rewrites it here and in the playlists and stats that point at it); [folder] is its path under the root ("" = root).
 * [trackId] and [chunkHash] are what lets a rescan recognize a moved or renamed file as the same track.
 */
@Entity(tableName = "tracks", indices = [Index("folder"), Index(value = ["trackId"], unique = true)])
data class Track(
    @PrimaryKey val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNo: Int,
    val discNo: Int,
    val durationMs: Long,
    val folder: String,
    val fileName: String,
    val size: Long,
    val modified: Long,
    /** The app's own stable id: survives a move or rename (the uri does not). Random, assigned once. */
    val trackId: String = UUID.randomUUID().toString(),
    /** Hash of two small audio chunks (see [Fingerprint]); "" = not computed yet. */
    @ColumnInfo(defaultValue = "") val chunkHash: String = "",
    @ColumnInfo(defaultValue = "") val genre: String = "",
    @ColumnInfo(defaultValue = "") val year: String = "",
    @ColumnInfo(defaultValue = "") val composer: String = "",
) {
    /** Normalized title / artist / album / track number: the tag part of the move fingerprint. */
    val tagKey: String get() = Fingerprint.tagKey(title, artist, album, trackNo)

    /** Album artist when tagged, else the track artist: albums and the Artists tab group on this. */
    val groupArtist: String get() = albumArtist.ifBlank { artist }
}

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Optional note from the create flow. */
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** Last edit (create, rename, add, move, remove), epoch ms; 0 = before v2. */
    @ColumnInfo(defaultValue = "0") val editedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    /** Cover: [COVER_MOSAIC], [COVER_GLITCH] or [COVER_IMAGE] (a copy in app storage, covers/<id>). */
    @ColumnInfo(defaultValue = "0") val cover: Int = COVER_MOSAIC,
    /** Absolute path of the user's cropped playlist image in app storage ("" = none). */
    @ColumnInfo(defaultValue = "") val coverPath: String = "",
) {
    companion object {
        const val COVER_MOSAIC = 0
        const val COVER_GLITCH = 1
        const val COVER_IMAGE = 2
    }
}

@Entity(
    tableName = "playlist_items",
    foreignKeys = [ForeignKey(entity = Playlist::class, parentColumns = ["id"], childColumns = ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId")],
)
data class PlaylistItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackUri: String,
    val position: Int,
)

@Dao
interface TrackDao {
    /** In a transaction on purpose: one snapshot for the whole read, so a CursorWindow refill never crosses a concurrent write. */
    @Transaction
    @Query("SELECT * FROM tracks")
    fun observe(): Flow<List<Track>>

    @Transaction
    @Query("SELECT * FROM tracks")
    suspend fun all(): List<Track>

    @Transaction
    @Query("SELECT * FROM tracks WHERE uri IN (:uris)")
    suspend fun byUris(uris: List<String>): List<Track>

    @Upsert
    suspend fun upsert(tracks: List<Track>)

    @Query("DELETE FROM tracks WHERE uri IN (:uris)")
    suspend fun delete(uris: List<String>)

    @Query("DELETE FROM tracks")
    suspend fun clear()

    @Query("UPDATE tracks SET trackId = :trackId WHERE uri = :uri")
    suspend fun setTrackId(uri: String, trackId: String)

    @Query("UPDATE tracks SET chunkHash = :hash WHERE uri = :uri")
    suspend fun setHash(uri: String, hash: String)
}

@Dao
abstract class PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    abstract fun observe(): Flow<List<Playlist>>

    @Transaction
    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position")
    abstract fun observeItems(): Flow<List<PlaylistItem>>

    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    abstract suspend fun all(): List<Playlist>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY position")
    abstract suspend fun items(id: Long): List<PlaylistItem>

    @Insert
    abstract suspend fun insert(playlist: Playlist): Long

    @Query("UPDATE playlists SET name = :name, editedAt = :at WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String, at: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET editedAt = :at WHERE id = :id")
    abstract suspend fun touch(id: Long, at: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET pinned = :pinned WHERE id = :id")
    abstract suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE playlists SET cover = :cover, coverPath = :path, editedAt = :at WHERE id = :id")
    abstract suspend fun setCover(id: Long, cover: Int, path: String, at: Long = System.currentTimeMillis())

    @Query("SELECT * FROM playlists WHERE id = :id")
    abstract suspend fun byId(id: Long): Playlist?

    @Query("DELETE FROM playlists WHERE id = :id")
    protected abstract suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    protected abstract suspend fun deleteItemsOf(id: Long)

    @Insert
    protected abstract suspend fun insertItems(items: List<PlaylistItem>)

    @Update
    protected abstract suspend fun updateItems(items: List<PlaylistItem>)

    @Query("DELETE FROM playlist_items WHERE id = :itemId")
    protected abstract suspend fun deleteItem(itemId: Long)

    @Transaction
    @Query("SELECT * FROM playlist_items WHERE trackUri IN (:uris)")
    abstract suspend fun itemsFor(uris: List<String>): List<PlaylistItem>

    @Query("UPDATE playlist_items SET trackUri = :uri WHERE id = :itemId")
    abstract suspend fun repointItem(itemId: Long, uri: String)

    @Query("DELETE FROM playlist_items WHERE id IN (:ids)")
    abstract suspend fun deleteItems(ids: List<Long>)

    @Query("UPDATE playlist_items SET position = :position WHERE id = :itemId")
    abstract suspend fun setPosition(itemId: Long, position: Int)

    /** Drops entries whose file left the library (after a rescan). */
    @Query("DELETE FROM playlist_items WHERE trackUri NOT IN (SELECT uri FROM tracks)")
    abstract suspend fun pruneMissing()

    @Transaction
    open suspend fun delete(id: Long) {
        deleteItemsOf(id)
        deletePlaylist(id)
    }

    @Transaction
    open suspend fun add(playlistId: Long, uris: List<String>) {
        val start = items(playlistId).size
        insertItems(uris.mapIndexed { i, uri -> PlaylistItem(playlistId = playlistId, trackUri = uri, position = start + i) })
        touch(playlistId)
    }

    @Transaction
    open suspend fun move(playlistId: Long, from: Int, to: Int) {
        val list = items(playlistId).toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        list.add(to, list.removeAt(from))
        renumber(list)
        touch(playlistId)
    }

    @Transaction
    open suspend fun remove(playlistId: Long, itemId: Long) {
        deleteItem(itemId)
        renumber(items(playlistId))
        touch(playlistId)
    }

    private suspend fun renumber(list: List<PlaylistItem>) {
        updateItems(list.mapIndexed { i, item -> item.copy(position = i) })
    }
}

/**
 * v2 (redesign): track_stats (plays, added date, favourite) and playlist note/edited/pinned/cover. Auto-migrated.
 * v3 (rescan identity): tracks.trackId (stable id) and tracks.chunkHash (fingerprint), see [MIGRATION_2_3].
 * v4 (playlist image): playlists.coverPath, see [MIGRATION_3_4].
 */
@Database(
    entities = [Track::class, Playlist::class, PlaylistItem::class, TrackStats::class],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class OniDb : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun playlists(): PlaylistDao
    abstract fun stats(): StatsDao

    companion object {
        @Volatile private var instance: OniDb? = null

        fun get(context: Context): OniDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, OniDb::class.java, "oniplayer.db")
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build().also { instance = it }
        }
    }
}

/** Adds the stable track id (a random id per existing row) and the empty fingerprint hash. Rows keep everything else. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tracks ADD COLUMN trackId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tracks ADD COLUMN chunkHash TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE tracks SET trackId = lower(hex(randomblob(16)))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_tracks_trackId ON tracks (trackId)")
    }
}

/** v4 (playlist image): playlists.coverPath. Existing rows keep everything and get "". */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE playlists ADD COLUMN coverPath TEXT NOT NULL DEFAULT ''")
    }
}

/** v5 (tag search): tracks.genre, tracks.year, tracks.composer. Existing rows keep everything and get "". */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tracks ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tracks ADD COLUMN year TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tracks ADD COLUMN composer TEXT NOT NULL DEFAULT ''")
    }
}

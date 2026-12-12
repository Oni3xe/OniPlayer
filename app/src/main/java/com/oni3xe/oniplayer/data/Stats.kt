package com.oni3xe.oniplayer.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Local-only listening stats for one file (never leaves the device). [addedAt] is when the scanner
 * first saw the file (0 = before stats existed: Recently Added falls back to the file's mtime).
 */
@Entity(tableName = "track_stats")
data class TrackStats(
    @PrimaryKey val uri: String,
    val playCount: Int = 0,
    val lastPlayedAt: Long = 0,
    val addedAt: Long = 0,
    val favourite: Boolean = false,
)

@Dao
interface StatsDao {
    @Transaction
    @Query("SELECT * FROM track_stats")
    fun observe(): Flow<List<TrackStats>>

    @Transaction
    @Query("SELECT * FROM track_stats WHERE uri IN (:uris)")
    suspend fun getAll(uris: List<String>): List<TrackStats>

    @androidx.room.Upsert
    suspend fun put(stats: TrackStats)

    @Query("DELETE FROM track_stats WHERE uri IN (:uris)")
    suspend fun deleteAll(uris: List<String>)

    @Query("SELECT * FROM track_stats WHERE uri = :uri")
    suspend fun get(uri: String): TrackStats?

    /** First sighting of each uri; existing rows keep their date. */
    @Query("INSERT OR IGNORE INTO track_stats (uri, playCount, lastPlayedAt, addedAt, favourite) VALUES (:uri, 0, 0, :at, 0)")
    suspend fun markAdded(uri: String, at: Long)

    @Query("INSERT OR IGNORE INTO track_stats (uri, playCount, lastPlayedAt, addedAt, favourite) VALUES (:uri, 0, 0, 0, 0)")
    suspend fun ensure(uri: String)

    @Query("UPDATE track_stats SET playCount = playCount + 1, lastPlayedAt = :at WHERE uri = :uri")
    suspend fun bumpPlay(uri: String, at: Long)

    @Query("UPDATE track_stats SET favourite = :on WHERE uri = :uri")
    suspend fun setFavourite(uri: String, on: Boolean)

    @Query("DELETE FROM track_stats WHERE uri NOT IN (SELECT uri FROM tracks)")
    suspend fun pruneMissing()
}

/**
 * When a play counts toward Most Played: the listener heard at least half the track or
 * [MIN_MS], whichever is shorter (so short tracks count, and skipping after a few seconds does not).
 */
object PlayCountRule {
    const val MIN_MS = 30_000L

    fun threshold(durationMs: Long): Long = if (durationMs <= 0) MIN_MS else minOf(MIN_MS, durationMs / 2).coerceAtLeast(1)

    fun counts(listenedMs: Long, durationMs: Long): Boolean = listenedMs >= threshold(durationMs)
}

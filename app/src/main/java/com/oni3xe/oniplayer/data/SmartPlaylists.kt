package com.oni3xe.oniplayer.data

/** The two built-in smart lists. Their ids are negative so they never clash with Room playlist ids. */
enum class SmartList(val id: Long, val title: String) {
    MostPlayed(-1, "Most Played"),
    RecentlyAdded(-2, "Recently Added");

    companion object {
        fun byId(id: Long): SmartList? = entries.firstOrNull { it.id == id }
    }
}

/** Pure queries over the library and the local stats table. */
object SmartPlaylists {
    const val LIMIT = 50

    /** Played tracks, most plays first; ties go to the most recently played, then title. */
    fun mostPlayed(tracks: List<Track>, stats: Map<String, TrackStats>, limit: Int = LIMIT): List<Track> =
        tracks.mapNotNull { t -> stats[t.uri]?.takeIf { it.playCount > 0 }?.let { t to it } }
            .sortedWith(compareByDescending<Pair<Track, TrackStats>> { it.second.playCount }.thenByDescending { it.second.lastPlayedAt }.thenBy { it.first.title.lowercase() })
            .take(limit)
            .map { it.first }

    /** When a track joined the library: the scanner's first sighting, else the file's modified time. */
    fun addedAt(track: Track, stats: TrackStats?): Long = stats?.addedAt?.takeIf { it > 0 } ?: track.modified

    /** Newest first, at most [limit] tracks. */
    fun recentlyAdded(tracks: List<Track>, stats: Map<String, TrackStats>, limit: Int = LIMIT): List<Track> =
        tracks.sortedWith(compareByDescending<Track> { addedAt(it, stats[it.uri]) }.thenBy { it.title.lowercase() }).take(limit)

    fun tracks(list: SmartList, tracks: List<Track>, stats: Map<String, TrackStats>): List<Track> = when (list) {
        SmartList.MostPlayed -> mostPlayed(tracks, stats)
        SmartList.RecentlyAdded -> recentlyAdded(tracks, stats)
    }
}

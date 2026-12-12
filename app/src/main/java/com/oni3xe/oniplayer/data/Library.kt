package com.oni3xe.oniplayer.data

data class Album(val key: String, val title: String, val artist: String, val tracks: List<Track>) {
    val artUri: String? get() = tracks.firstOrNull()?.uri
}

data class Artist(val name: String, val albums: List<Album>) {
    val tracks: List<Track> get() = albums.flatMap { it.tracks }
}

data class FolderView(val path: String, val folders: List<String>, val tracks: List<Track>)

data class SearchResults(val artists: List<Artist>, val albums: List<Album>, val songs: List<Track>) {
    val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty()
}

/** Pure, immutable views over the indexed tracks for the four tabs and search. */
class Library(val tracks: List<Track>) {
    val byUri: Map<String, Track> = tracks.associateBy { it.uri }
    val songs: List<Track> = tracks.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Track::title).thenBy(String.CASE_INSENSITIVE_ORDER, Track::artist))
    val albums: List<Album> = tracks
        .groupBy { albumKey(it) }
        .map { (key, list) -> list.sortedWith(ALBUM_ORDER).let { Album(key, it.first().album, it.first().groupArtist, it) } }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Album::title).thenBy(String.CASE_INSENSITIVE_ORDER, Album::artist))
    val artists: List<Artist> = albums
        .groupBy { it.artist }
        .map { (name, list) -> Artist(name, list) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Artist::name))
    private val albumByKey = albums.associateBy { it.key }

    fun album(key: String): Album? = albumByKey[key]
    fun artist(name: String): Artist? = artists.firstOrNull { it.name == name }

    /** Sub-folders and files directly in [path] ("" = the scanned root). */
    fun folder(path: String): FolderView {
        val prefix = if (path.isEmpty()) "" else "$path/"
        val subs = sortedSetOf(String.CASE_INSENSITIVE_ORDER)
        val here = ArrayList<Track>()
        for (t in tracks) {
            if (t.folder == path) here += t
            else if (t.folder.startsWith(prefix) && (path.isNotEmpty() || t.folder.isNotEmpty())) subs += t.folder.removePrefix(prefix).substringBefore('/')
        }
        return FolderView(path, subs.toList(), here.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Track::fileName)))
    }

    /** One query over title, artist and album; results grouped by type. */
    fun search(query: String): SearchResults {
        val q = query.trim()
        if (q.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
        fun String.hit() = contains(q, ignoreCase = true)
        return SearchResults(
            artists = artists.filter { a -> a.name.hit() || a.tracks.any { it.artist.hit() } },
            albums = albums.filter { it.title.hit() },
            songs = songs.filter { it.title.hit() || it.artist.hit() || it.album.hit() },
        )
    }

    companion object {
        fun albumKey(t: Track) = "${t.album.lowercase()}\u0000${t.groupArtist.lowercase()}"

        /** Disc, then track number (untagged numbers last), then title. */
        val ALBUM_ORDER: Comparator<Track> = compareBy<Track>({ it.discNo.coerceAtLeast(1) }, { if (it.trackNo > 0) it.trackNo else Int.MAX_VALUE })
            .thenBy(String.CASE_INSENSITIVE_ORDER, Track::title)
    }
}

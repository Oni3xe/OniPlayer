package com.oni3xe.oniplayer.data

data class Album(val key: String, val title: String, val artist: String, val tracks: List<Track>) {
    val artUri: String? get() = tracks.firstOrNull()?.uri
}

data class Artist(val name: String, val albums: List<Album>) {
    val tracks: List<Track> get() = albums.flatMap { it.tracks }
}

data class FolderView(val path: String, val folders: List<String>, val tracks: List<Track>)

/** Which field of a track matched a search query. */
enum class SearchMatchField(val label: String) {
    Title("TITLE"),
    Artist("ARTIST"),
    Album("ALBUM"),
    AlbumArtist("ALBUM ARTIST"),
    Genre("GENRE"),
    Year("YEAR"),
    Composer("COMPOSER"),
}

data class SongSearchHit(val track: Track, val matchedBy: List<SearchMatchField>)

data class TagSearchGroup(val field: SearchMatchField, val tracks: List<Track>)

data class SearchResults(
    val artists: List<Artist>,
    val albums: List<Album>,
    val songs: List<Track>,
    val songHits: List<SongSearchHit> = emptyList(),
    val tagGroups: List<TagSearchGroup> = emptyList(),
) {
    val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty() && tagGroups.isEmpty()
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

    /**
     * One query over title, artist, album, album artist, genre, year and composer.
     * Results are grouped by type and tagged with which fields matched.
     */
    fun search(query: String): SearchResults {
        val q = query.trim()
        if (q.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
        fun String.hit() = isNotEmpty() && contains(q, ignoreCase = true)

        val hits = ArrayList<SongSearchHit>()
        val byGenre = ArrayList<Track>()
        val byAlbumArtist = ArrayList<Track>()
        val byYear = ArrayList<Track>()
        val byComposer = ArrayList<Track>()

        for (t in songs) {
            val matched = ArrayList<SearchMatchField>(4)
            if (t.title.hit()) matched += SearchMatchField.Title
            if (t.artist.hit()) matched += SearchMatchField.Artist
            if (t.album.hit()) matched += SearchMatchField.Album
            if (t.albumArtist.hit()) { matched += SearchMatchField.AlbumArtist; byAlbumArtist += t }
            if (t.genre.hit()) { matched += SearchMatchField.Genre; byGenre += t }
            if (t.year.hit()) { matched += SearchMatchField.Year; byYear += t }
            if (t.composer.hit()) { matched += SearchMatchField.Composer; byComposer += t }
            if (matched.isNotEmpty()) hits += SongSearchHit(t, matched)
        }

        val groups = buildList {
            if (byGenre.isNotEmpty()) add(TagSearchGroup(SearchMatchField.Genre, byGenre))
            if (byAlbumArtist.isNotEmpty()) add(TagSearchGroup(SearchMatchField.AlbumArtist, byAlbumArtist))
            if (byYear.isNotEmpty()) add(TagSearchGroup(SearchMatchField.Year, byYear))
            if (byComposer.isNotEmpty()) add(TagSearchGroup(SearchMatchField.Composer, byComposer))
        }

        return SearchResults(
            artists = artists.filter { a -> a.name.hit() || a.tracks.any { it.artist.hit() } },
            albums = albums.filter { it.title.hit() },
            songs = hits.map { it.track },
            songHits = hits,
            tagGroups = groups,
        )
    }

    companion object {
        fun albumKey(t: Track) = "${t.album.lowercase()}\u0000${t.groupArtist.lowercase()}"

        /** Disc, then track number (untagged numbers last), then title. */
        val ALBUM_ORDER: Comparator<Track> = compareBy<Track>({ it.discNo.coerceAtLeast(1) }, { if (it.trackNo > 0) it.trackNo else Int.MAX_VALUE })
            .thenBy(String.CASE_INSENSITIVE_ORDER, Track::title)
    }
}

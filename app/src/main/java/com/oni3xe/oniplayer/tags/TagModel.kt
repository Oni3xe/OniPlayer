package com.oni3xe.oniplayer.tags

import org.json.JSONObject

/** The tag fields the editor shows. Blank = absent. Numbers are kept as text so "03" stays "03". */
data class TagFields(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val track: String = "",
    val trackTotal: String = "",
    val disc: String = "",
    val discTotal: String = "",
    val year: String = "",
    val genre: String = "",
) {
    operator fun get(f: TagField): String = when (f) {
        TagField.Title -> title
        TagField.Artist -> artist
        TagField.Album -> album
        TagField.AlbumArtist -> albumArtist
        TagField.Track -> track
        TagField.TrackTotal -> trackTotal
        TagField.Disc -> disc
        TagField.DiscTotal -> discTotal
        TagField.Year -> year
        TagField.Genre -> genre
    }

    fun with(f: TagField, v: String): TagFields = when (f) {
        TagField.Title -> copy(title = v)
        TagField.Artist -> copy(artist = v)
        TagField.Album -> copy(album = v)
        TagField.AlbumArtist -> copy(albumArtist = v)
        TagField.Track -> copy(track = v)
        TagField.TrackTotal -> copy(trackTotal = v)
        TagField.Disc -> copy(disc = v)
        TagField.DiscTotal -> copy(discTotal = v)
        TagField.Year -> copy(year = v)
        TagField.Genre -> copy(genre = v)
    }

    /** Trimmed copy (what gets written). */
    fun normalized(): TagFields = TagField.entries.fold(this) { acc, f -> acc.with(f, acc[f].trim()) }

    fun toJson(): JSONObject = JSONObject().also { o -> TagField.entries.forEach { o.put(it.key, this[it]) } }

    companion object {
        fun fromJson(o: JSONObject): TagFields = TagField.entries.fold(TagFields()) { acc, f -> acc.with(f, o.optString(f.key, "")) }
    }
}

/** Field ids, labels and the album-wide subset ("Apply album fields to all N tracks"). */
enum class TagField(val key: String, val label: String, val numeric: Boolean = false, val albumWide: Boolean = false) {
    Title("title", "Title"),
    Artist("artist", "Artist"),
    Album("album", "Album", albumWide = true),
    AlbumArtist("albumArtist", "Album artist", albumWide = true),
    Track("track", "Track #", numeric = true),
    TrackTotal("trackTotal", "Of", numeric = true, albumWide = true),
    Disc("disc", "Disc", numeric = true),
    DiscTotal("discTotal", "Of", numeric = true, albumWide = true),
    Year("year", "Year", numeric = true, albumWide = true),
    Genre("genre", "Genre", albumWide = true),
}

data class FieldChange(val field: TagField, val from: String, val to: String)

/** Pure editor logic: diffs, validation and album-wide apply. */
object TagEdits {
    fun diff(original: TagFields, edited: TagFields): List<FieldChange> {
        val a = original.normalized()
        val b = edited.normalized()
        return TagField.entries.filter { a[it] != b[it] }.map { FieldChange(it, a[it], b[it]) }
    }

    /** Numeric fields must be empty or 1-4 digits. */
    fun invalid(edited: TagFields): List<TagField> = TagField.entries.filter { f ->
        val v = edited[f].trim()
        f.numeric && v.isNotEmpty() && (!v.all(Char::isDigit) || v.length > 4)
    }

    /** [other] with the album-wide fields that changed in this edit copied over; its own fields are kept. */
    fun applyAlbumFields(changes: List<FieldChange>, other: TagFields): TagFields =
        changes.filter { it.field.albumWide }.fold(other) { acc, c -> acc.with(c.field, c.to) }
}

/** What the artwork should become on write. */
sealed interface ArtworkChange {
    data object Keep : ArtworkChange
    data object Remove : ArtworkChange
    class Replace(val mime: String, val bytes: ByteArray) : ArtworkChange
}

/**
 * The original tags of one file, saved before its first write. Later writes keep the first backup,
 * so Restore always goes back to what the file had before OniPlayer touched it.
 */
data class TagBackup(
    val uri: String,
    val fileName: String,
    val savedAt: Long,
    val fields: TagFields,
    /** File name of the saved picture next to the JSON, or null when the file had none. */
    val artworkFile: String?,
    val artworkMime: String?,
) {
    fun toJson(): String = JSONObject()
        .put("schema", SCHEMA)
        .put("uri", uri)
        .put("fileName", fileName)
        .put("savedAt", savedAt)
        .put("fields", fields.toJson())
        .put("artworkFile", artworkFile ?: JSONObject.NULL)
        .put("artworkMime", artworkMime ?: JSONObject.NULL)
        .toString(2)

    companion object {
        const val SCHEMA = "oniplayer.tagbackup/1"

        fun fromJson(text: String): TagBackup? = runCatching {
            val o = JSONObject(text)
            require(o.optString("schema") == SCHEMA)
            TagBackup(
                uri = o.getString("uri"),
                fileName = o.optString("fileName"),
                savedAt = o.optLong("savedAt"),
                fields = TagFields.fromJson(o.getJSONObject("fields")),
                artworkFile = if (o.isNull("artworkFile")) null else o.optString("artworkFile").ifEmpty { null },
                artworkMime = if (o.isNull("artworkMime")) null else o.optString("artworkMime").ifEmpty { null },
            )
        }.getOrNull()
    }
}

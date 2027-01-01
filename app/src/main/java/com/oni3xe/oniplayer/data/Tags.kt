package com.oni3xe.oniplayer.data

/** Raw tag strings as the retriever returns them (null or blank = missing). */
data class RawTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val track: String? = null,
    val disc: String? = null,
    val durationMs: Long? = null,
    val genre: String? = null,
    val year: String? = null,
    val composer: String? = null,
)

/** Fallback rules for untagged files: file name as title, Unknown artist and album. */
object TagRules {
    const val UNKNOWN = "Unknown"
    private val YEAR_REGEX = Regex("""\b(\d{4})\b""")

    fun titleFromFile(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        return base.trim().ifEmpty { fileName }
    }

    /** "3", "3/12", " 03 " -> 3; anything else -> 0 (unknown). */
    fun number(raw: String?): Int = raw?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0

    /** Extracts a 4-digit year ("2020-05-14" -> "2020"), or returns cleaned text if short, else "". */
    fun year(raw: String?): String {
        val s = raw.clean() ?: return ""
        return YEAR_REGEX.find(s)?.groupValues?.get(1) ?: s
    }

    fun toTrack(raw: RawTags, uri: String, fileName: String, folder: String, size: Long, modified: Long) = Track(
        uri = uri,
        title = raw.title.clean() ?: titleFromFile(fileName),
        artist = raw.artist.clean() ?: UNKNOWN,
        album = raw.album.clean() ?: UNKNOWN,
        albumArtist = raw.albumArtist.clean() ?: "",
        trackNo = number(raw.track),
        discNo = number(raw.disc),
        durationMs = raw.durationMs?.coerceAtLeast(0) ?: 0,
        folder = folder,
        fileName = fileName,
        size = size,
        modified = modified,
        genre = raw.genre.clean() ?: "",
        year = year(raw.year),
        composer = raw.composer.clean() ?: "",
    )

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}

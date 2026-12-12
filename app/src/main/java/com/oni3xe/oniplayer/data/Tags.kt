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
)

/** Fallback rules for untagged files: file name as title, Unknown artist and album. */
object TagRules {
    const val UNKNOWN = "Unknown"

    fun titleFromFile(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        return base.trim().ifEmpty { fileName }
    }

    /** "3", "3/12", " 03 " -> 3; anything else -> 0 (unknown). */
    fun number(raw: String?): Int = raw?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0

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
    )

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}

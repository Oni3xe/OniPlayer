package com.oni3xe.oniplayer.tags

import java.io.File
import java.util.logging.Level
import java.util.logging.Logger
import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag

/** Tags read from a file: the fields, the first picture, and labels for the editor footer. */
class FileTags(
    val fields: TagFields,
    val artMime: String?,
    val art: ByteArray?,
    /** "VORBIS COMMENT", "ID3v2.4", "MP4 ATOMS", ... */
    val tagKind: String,
    /** "FLAC", "MP3", ... */
    val format: String,
)

/**
 * jaudiotagger (LGPL-2.1-or-later, used unmodified as a library) on a plain file. Callers copy the
 * SAF document to a temp file first and copy it back after [write]. Works on the JVM too (unit tests).
 */
object TagFileIo {
    private val FIELD_KEYS = mapOf(
        TagField.Title to FieldKey.TITLE,
        TagField.Artist to FieldKey.ARTIST,
        TagField.Album to FieldKey.ALBUM,
        TagField.AlbumArtist to FieldKey.ALBUM_ARTIST,
        TagField.Track to FieldKey.TRACK,
        TagField.TrackTotal to FieldKey.TRACK_TOTAL,
        TagField.Disc to FieldKey.DISC_NO,
        TagField.DiscTotal to FieldKey.DISC_TOTAL,
        TagField.Year to FieldKey.YEAR,
        TagField.Genre to FieldKey.GENRE,
    )

    @Volatile private var configured = false

    /** Quiet logging; [android] switches artwork handling off javax.imageio. */
    fun configure(android: Boolean) {
        if (configured) return
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
        TagOptionSingleton.getInstance().isAndroid = android
        configured = true
    }

    fun read(file: File): FileTags {
        configure(android = isAndroid())
        val af = AudioFileIO.read(file)
        val tag: Tag? = af.tag
        val fields = if (tag == null) TagFields() else TagField.entries.fold(TagFields()) { acc, f ->
            acc.with(f, runCatching { tag.getFirst(FIELD_KEYS.getValue(f)) }.getOrNull().orEmpty())
        }
        val art = runCatching { tag?.firstArtwork }.getOrNull()
        return FileTags(fields, art?.mimeType?.ifEmpty { null }, art?.binaryData, kindOf(tag, af), af.audioHeader?.format?.uppercase()?.substringBefore(' ').orEmpty())
    }

    /** Writes [fields] (blank = delete the field) and [artwork] into [file] in place. */
    fun write(file: File, fields: TagFields, artwork: ArtworkChange) {
        configure(android = isAndroid())
        val af = AudioFileIO.read(file)
        val tag = af.tagOrCreateAndSetDefault
        val f = fields.normalized()
        for (field in TagField.entries) {
            val key = FIELD_KEYS.getValue(field)
            val v = f[field]
            if (v.isEmpty()) runCatching { tag.deleteField(key) } else tag.setField(key, v)
        }
        when (artwork) {
            ArtworkChange.Keep -> Unit
            ArtworkChange.Remove -> tag.deleteArtworkField()
            is ArtworkChange.Replace -> {
                tag.deleteArtworkField()
                val a = ArtworkFactory.getNew()
                a.binaryData = artwork.bytes
                a.mimeType = artwork.mime
                a.pictureType = 3 // front cover
                a.description = ""
                tag.setField(a)
            }
        }
        af.commit()
    }

    private fun kindOf(tag: Tag?, af: AudioFile): String = when (tag) {
        is FlacTag, is VorbisCommentTag -> "VORBIS COMMENT"
        is AbstractID3v2Tag -> "ID3v2." + tag.majorVersion
        is Mp4Tag -> "MP4 ATOMS"
        null -> "NO TAG"
        else -> tag.javaClass.simpleName.removeSuffix("Tag").uppercase()
    }

    private fun isAndroid(): Boolean = System.getProperty("java.vm.vendor").orEmpty().contains("Android", ignoreCase = true) ||
        System.getProperty("java.vendor").orEmpty().contains("Android", ignoreCase = true)
}

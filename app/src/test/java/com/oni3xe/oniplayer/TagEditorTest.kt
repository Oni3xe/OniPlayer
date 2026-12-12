package com.oni3xe.oniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.tags.ArtworkChange
import com.oni3xe.oniplayer.tags.FieldChange
import com.oni3xe.oniplayer.tags.TagBackup
import com.oni3xe.oniplayer.tags.TagBackupStore
import com.oni3xe.oniplayer.tags.TagEdits
import com.oni3xe.oniplayer.tags.TagField
import com.oni3xe.oniplayer.tags.TagFields
import com.oni3xe.oniplayer.tags.TagFileIo
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Tag editor model: diffs, validation, album-wide apply, the backup sidecar, and real file writes (jaudiotagger). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class TagEditorTest {
    private val orig = TagFields("Chippin' In", "Samurai", "Never Fade Away", "Samurai", "1", "12", "1", "1", "2020", "Rock")

    @Test fun diffIgnoresWhitespaceAndListsChanges() {
        val edited = orig.copy(title = " Chippin' In ", genre = "Darksynth", year = "2077")
        assertEquals(listOf(FieldChange(TagField.Year, "2020", "2077"), FieldChange(TagField.Genre, "Rock", "Darksynth")), TagEdits.diff(orig, edited))
        assertTrue(TagEdits.diff(orig, orig).isEmpty())
    }

    @Test fun numericFieldsAreValidated() {
        assertEquals(listOf(TagField.Track, TagField.Year), TagEdits.invalid(orig.copy(track = "1a", year = "20777")))
        assertTrue(TagEdits.invalid(orig.copy(track = "", disc = " 2 ")).isEmpty())
    }

    @Test fun albumFieldsApplyOnlyAlbumWideChanges() {
        val changes = TagEdits.diff(orig, orig.copy(title = "New", album = "Never Fade Away (2077)", genre = "Darksynth"))
        val other = TagFields(title = "Black Dog", artist = "Samurai", album = "Never Fade Away", track = "2", genre = "Rock")
        val r = TagEdits.applyAlbumFields(changes, other)
        assertEquals("Black Dog", r.title)
        assertEquals("2", r.track)
        assertEquals("Never Fade Away (2077)", r.album)
        assertEquals("Darksynth", r.genre)
    }

    @Test fun fieldsAndBackupRoundTripJson() {
        assertEquals(orig, TagFields.fromJson(orig.toJson()))
        val b = TagBackup("content://x/1", "01.flac", 42, orig, "abc.art", "image/png")
        assertEquals(b, TagBackup.fromJson(b.toJson()))
        assertNull(TagBackup.fromJson("{not json"))
        assertEquals(TagBackup.SCHEMA, org.json.JSONObject(b.toJson()).getString("schema"))
    }

    @Test fun backupStoreKeepsTheFirstOriginal() {
        val dir = Files.createTempDirectory("tagbak").toFile()
        val store = TagBackupStore(dir)
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fa.flac"
        assertFalse(store.has(uri))
        assertTrue(store.saveIfAbsent(uri, "a.flac", orig, "image/jpeg", byteArrayOf(7, 7), 1))
        assertFalse("second write keeps the first backup", store.saveIfAbsent(uri, "a.flac", orig.copy(title = "edited"), null, null, 2))
        val b = store.load(uri)!!
        assertEquals("Chippin' In", b.fields.title)
        assertEquals(1L, b.savedAt)
        assertArrayEquals(byteArrayOf(7, 7), store.artwork(b))
        assertNull(store.load("content://other"))
        store.delete(uri)
        assertFalse(store.has(uri))
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    private fun fixture(name: String): File {
        val src = requireNotNull(javaClass.classLoader!!.getResourceAsStream("tags/" + name))
        val f = File(Files.createTempDirectory("tagio").toFile(), name)
        src.use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }

    private fun roundTrip(name: String, kindPrefix: String) {
        val f = fixture(name)
        val before = TagFileIo.read(f)
        assertEquals("Orig", before.fields.title)
        assertEquals("Samurai", before.fields.artist)
        assertTrue(before.tagKind, before.tagKind.startsWith(kindPrefix))
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        val edited = orig.copy(title = "Ünïcode ✦ Title", artist = "")
        TagFileIo.write(f, edited, ArtworkChange.Replace("image/png", png))
        val after = TagFileIo.read(f)
        assertEquals("Ünïcode ✦ Title", after.fields.title)
        assertEquals("blank deletes the field", "", after.fields.artist)
        assertEquals("Never Fade Away", after.fields.album)
        assertEquals("1", after.fields.track)
        assertEquals("Rock", after.fields.genre)
        assertArrayEquals(png, after.art)
        TagFileIo.write(f, after.fields, ArtworkChange.Remove)
        assertNull(TagFileIo.read(f).art)
        // Restore = write the backed-up fields back.
        TagFileIo.write(f, before.fields, ArtworkChange.Keep)
        assertEquals(before.fields.normalized(), TagFileIo.read(f).fields.normalized())
        assertNotNull(TagFileIo.read(f).format)
    }

    @Test fun flacRoundTrip() = roundTrip("silence.flac", "VORBIS")
    @Test fun mp3RoundTrip() = roundTrip("silence.mp3", "ID3v2")
}

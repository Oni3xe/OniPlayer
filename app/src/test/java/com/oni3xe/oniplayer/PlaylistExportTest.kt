package com.oni3xe.oniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.export.ExportArt
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.export.ExportOptions
import com.oni3xe.oniplayer.export.ExportPlace
import com.oni3xe.oniplayer.export.ExportTrack
import com.oni3xe.oniplayer.export.M3uParser
import com.oni3xe.oniplayer.export.PathMode
import com.oni3xe.oniplayer.export.PlaylistExporter
import com.oni3xe.oniplayer.export.SafPaths
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M3U / M3U8 / JSON writers, path modes, artwork embedding, SAF path helpers and M3U import matching. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class PlaylistExportTest {
    private val tracks = listOf(
        ExportTrack("Chippin' In", "Samurai", "Never Fade Away", "Samurai", 1, 0, 211_400, "Samurai/Never Fade Away/01 Chippin' In.flac"),
        ExportTrack("Black Dog", "Samurai", "Never Fade Away", "Samurai", 2, 0, 246_000, "Samurai/Never Fade Away/02 Black Dog.flac"),
        ExportTrack("Héllo \"Ünïcode\"", "Kerry", "Us Cracks", "", 0, 0, 0, "Kerry/Hello.mp3"),
    )
    private val inRoot = ExportPlace("/storage/emulated/0/Music", "Playlists")

    private fun lines(f: ExportFormat, paths: PathMode, place: ExportPlace = inRoot, extinf: Boolean = true, header: Boolean = true) =
        PlaylistExporter.render("Night drive", tracks, ExportOptions(f, paths, extinf, header), place).text.trimEnd('\n').split('\n')

    @Test fun m3u8RelativeWithHeaderAndExtinf() {
        val l = lines(ExportFormat.M3U8, PathMode.RELATIVE)
        assertEquals("#EXTM3U", l[0])
        assertEquals("#PLAYLIST:Night drive", l[1])
        assertEquals("#EXTINF:211,Samurai - Chippin' In", l[2])
        assertEquals("../Samurai/Never Fade Away/01 Chippin' In.flac", l[3])
        assertEquals("#EXTINF:-1,Kerry - Héllo \"Ünïcode\"", l[6])
        assertEquals(8, l.size)
    }

    @Test fun absoluteAndFilenameModes() {
        assertEquals("/storage/emulated/0/Music/Samurai/Never Fade Away/01 Chippin' In.flac", lines(ExportFormat.M3U8, PathMode.ABSOLUTE)[3])
        assertEquals("01 Chippin' In.flac", lines(ExportFormat.M3U8, PathMode.FILENAME)[3])
    }

    @Test fun relativeFallsBackToAbsoluteOutsideRoot() {
        val out = ExportPlace("/storage/emulated/0/Music", null)
        assertEquals("/storage/emulated/0/Music/Kerry/Hello.mp3", PlaylistExporter.entryPath("Kerry/Hello.mp3", PathMode.RELATIVE, out))
        assertEquals("Kerry/Hello.mp3", PlaylistExporter.entryPath("Kerry/Hello.mp3", PathMode.ABSOLUTE, ExportPlace(null, null)))
        assertEquals("Hello.mp3", PlaylistExporter.entryPath("Kerry/Hello.mp3", PathMode.RELATIVE, ExportPlace(null, "Kerry")))
        assertEquals("Kerry/Hello.mp3", PlaylistExporter.entryPath("Kerry/Hello.mp3", PathMode.RELATIVE, ExportPlace(null, "")))
        assertEquals("../../Kerry/Hello.mp3", PlaylistExporter.relative("Kerry/Hello.mp3", "Lists/Car"))
    }

    @Test fun plainM3uHasNoDirectivesAndIsLatin1() {
        val r = PlaylistExporter.render("Night drive", tracks, ExportOptions(ExportFormat.M3U, PathMode.FILENAME, extinf = false, header = false), inRoot)
        assertEquals(listOf("01 Chippin' In.flac", "02 Black Dog.flac", "Hello.mp3"), r.text.trimEnd('\n').split('\n'))
        assertEquals("Night drive.m3u", r.fileName)
        assertEquals(3, r.lineCount)
        val withName = PlaylistExporter.render("x", tracks.drop(2), ExportOptions(ExportFormat.M3U, PathMode.FILENAME), inRoot)
        assertEquals(String(withName.bytes, Charsets.ISO_8859_1), withName.text) // é/Ü/ï are in Latin-1
        assertEquals(withName.text.length, withName.bytes.size)
    }

    @Test fun m3u8IsUtf8WithoutBom() {
        val r = PlaylistExporter.render("x", tracks, ExportOptions(ExportFormat.M3U8), inRoot)
        assertEquals('#'.code.toByte(), r.bytes[0])
        assertEquals(r.text, String(r.bytes, Charsets.UTF_8))
    }

    @Test fun jsonEmbedsDedupedArtworkAndParses() {
        val cover = ExportArt("image/jpeg", byteArrayOf(1, 2, 3, 4))
        val r = PlaylistExporter.render("Night \"drive\"", tracks, ExportOptions(ExportFormat.JSON, PathMode.RELATIVE), inRoot, "2026-12-11T20:47:00Z") { t ->
            if (t.album == "Never Fade Away") cover else null
        }
        val o = JSONObject(r.text)
        assertEquals(PlaylistExporter.JSON_SCHEMA, o.getString("schema"))
        assertEquals("Night \"drive\"", o.getString("name"))
        assertEquals(3, o.getInt("count"))
        val art = o.getJSONObject("artwork")
        assertEquals("one picture shared by two tracks is stored once", 1, art.length())
        val key = art.keys().next()
        assertEquals(40, key.length)
        assertEquals("AQIDBA==", art.getJSONObject(key).getString("base64"))
        assertTrue(Base64.getDecoder().decode(art.getJSONObject(key).getString("base64")).contentEquals(cover.bytes))
        val ts = o.getJSONArray("tracks")
        assertEquals(key, ts.getJSONObject(0).getString("art"))
        assertEquals(key, ts.getJSONObject(1).getString("art"))
        assertTrue(ts.getJSONObject(2).isNull("art"))
        assertEquals("Héllo \"Ünïcode\"", ts.getJSONObject(2).getString("title"))
        assertEquals("../Samurai/Never Fade Away/01 Chippin' In.flac", ts.getJSONObject(0).getString("path"))
        assertEquals(211_400L, ts.getJSONObject(0).getLong("durationMs"))
        assertEquals("Night _drive_.json", r.fileName)
    }

    @Test fun jsonWithoutArtworkHasNoArtKeys() {
        val r = PlaylistExporter.render("x", tracks, ExportOptions(ExportFormat.JSON, embedArtwork = false), inRoot) { ExportArt("image/png", byteArrayOf(9)) }
        val o = JSONObject(r.text)
        assertFalse(o.has("artwork"))
        assertFalse(o.getJSONArray("tracks").getJSONObject(0).has("art"))
        assertFalse(o.has("exported"))
    }

    @Test fun jsonEscapesControlCharacters() {
        assertEquals("\"a\\nb\\t\\u0001\\\\\"", PlaylistExporter.q("a\nb\t\u0001\\"))
        assertEquals(0, JSONObject(PlaylistExporter.render("x", emptyList(), ExportOptions(ExportFormat.JSON), inRoot).text).getJSONArray("tracks").length())
    }

    @Test fun safeNames() {
        assertEquals("AC_DC_ live_", PlaylistExporter.safeName(" AC/DC: live? "))
        assertEquals("playlist", PlaylistExporter.safeName(" .. "))
        assertEquals(120, PlaylistExporter.safeName("x".repeat(300)).length)
    }

    @Test fun safPaths() {
        assertEquals("/storage/emulated/0/Music", SafPaths.absolute("primary:Music"))
        assertEquals("/storage/1A2B-3C4D", SafPaths.absolute("1A2B-3C4D:"))
        assertNull(SafPaths.absolute("msf:123"))
        assertEquals("Playlists", SafPaths.relativeDir("primary:Music", "primary:Music/Playlists/a.m3u8"))
        assertEquals("", SafPaths.relativeDir("primary:Music", "primary:Music/a.m3u8"))
        assertNull(SafPaths.relativeDir("primary:Music", "primary:Download/a.m3u8"))
        assertNull(SafPaths.relativeDir("primary:Music", "1A2B-3C4D:Music/a.m3u8"))
    }

    @Test fun importParsesAndMatches() {
        val text = "\uFEFF#EXTM3U\n#EXTINF:211,Samurai - Chippin' In\n..\\Samurai\\Never Fade Away\\01 Chippin' In.flac\n\n/storage/emulated/0/Music/Kerry/Hello.mp3\nmissing.ogg\n"
        val e = M3uParser.entries(text)
        assertEquals(3, e.size)
        val lib = tracks.map { it.path } + "Other/Hello.mp3"
        assertEquals(listOf(0, 2), M3uParser.match(e, lib))
    }

    @Test fun exportRoundTripsThroughImport() {
        for (mode in PathMode.entries) {
            val text = PlaylistExporter.render("x", tracks, ExportOptions(ExportFormat.M3U8, mode), inRoot).text
            assertEquals(mode.name, listOf(0, 1, 2), M3uParser.match(M3uParser.entries(text), tracks.map { it.path }))
        }
    }
}

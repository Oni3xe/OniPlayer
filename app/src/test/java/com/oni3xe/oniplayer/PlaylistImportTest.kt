package com.oni3xe.oniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.export.ExportOptions
import com.oni3xe.oniplayer.export.ExportPlace
import com.oni3xe.oniplayer.export.ExportTrack
import com.oni3xe.oniplayer.export.ImportEntry
import com.oni3xe.oniplayer.export.ImportMatchKind
import com.oni3xe.oniplayer.export.ImportResult
import com.oni3xe.oniplayer.export.PathMode
import com.oni3xe.oniplayer.export.PlaylistExporter
import com.oni3xe.oniplayer.export.PlaylistImporter
import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class PlaylistImportTest {
    private val root = "/storage/emulated/0/Music"

    private fun t(path: String, title: String, artist: String = "Artist", album: String = "Album", ms: Long = 200_000) = Track(
        uri = "content://test/" + path, title = title, artist = artist, album = album, albumArtist = "",
        trackNo = 1, discNo = 1, durationMs = ms,
        folder = path.substringBeforeLast('/', ""), fileName = path.substringAfterLast('/'), size = 1, modified = 1,
    )

    private fun run(lib: List<Track>, vararg paths: String): ImportResult =
        PlaylistImporter.match(paths.mapIndexed { i, p -> ImportEntry(i + 1, p) }, lib, root, "Playlists")

    @Test fun normalizedPathVariants() {
        val lib = listOf(
            t("Björk/Hits/One + Two.flac", "One"),
            t("Other/One + Two.flac", "Other"),
            t("50%25/literal.mp3", "Literal"),
            t("50%/literal.mp3", "Decoded"),
        )
        val nfd = Normalizer.normalize("Björk/Hits/One + Two.flac", Normalizer.Form.NFD)
        val r = run(
            lib,
            "Björk/Hits/One + Two.flac",
            "/sdcard/Music/Björk/Hits/One + Two.flac",
            "/storage/emulated/0/Music/BJÖRK//Hits/./One + Two.flac",
            "/storage/self/primary/Music/Björk/Hits/One + Two.flac",
            "../Björk/Hits/One + Two.flac",
            "..\\Björk\\Hits\\One + Two.flac",
            nfd,
            "file:///sdcard/Music/Bj%C3%B6rk/Hits/One%20+%20Two.flac",
            "content://com.android.externalstorage.documents/document/primary%3AMusic%2FBj%C3%B6rk%2FHits%2FOne%20%2B%20Two.flac",
            "Bj%C3%B6rk/Hits/One%20%2B%20Two.flac",
            "50%25/literal.mp3",
            lib[0].uri,
        )
        assertEquals(List(10) { 0 } + listOf(2, 0), r.matches)
        assertTrue(r.kinds.all { it == ImportMatchKind.Path })
    }

    @Test fun sdCardPathsMatchOnlyTheSameVolume() {
        val lib = listOf(t("A/song.flac", "Song"), t("B/song.flac", "Other song", artist = "Other"))
        val r = PlaylistImporter.match(
            listOf(ImportEntry(1, "/storage/1a2b-3c4d/Music/A/song.flac")),
            lib, "/storage/1A2B-3C4D/Music",
        )
        assertEquals(listOf<Int?>(0), r.matches)
        assertEquals(listOf<ImportMatchKind?>(ImportMatchKind.Path), r.kinds)
    }

    @Test fun metadataFallbackNormalizesTagsAndChecksDuration() {
        val lib = listOf(
            t("new/a.flac", "Jóga (Live)", "Björk", "Homogenic", 203_000),
        )
        val e = ImportEntry(1, "old/renamed.mp3", title = "  JOGA -- live ", artist = "BJORK", album = "homogenic", durationMs = 200_000)
        val r = PlaylistImporter.match(listOf(e), lib, root)
        assertEquals(listOf<Int?>(0), r.matches)
        assertEquals(listOf<ImportMatchKind?>(ImportMatchKind.Metadata), r.kinds)

        val otherAlbum = PlaylistImporter.match(listOf(e.copy(album = "Retagged")), lib, root)
        assertEquals(listOf<Int?>(0), otherAlbum.matches)

        val tooLong = PlaylistImporter.match(listOf(e.copy(durationMs = 199_999)), lib, root)
        assertEquals(listOf<Int?>(null), tooLong.matches)
        assertEquals(listOf(1), tooLong.unmatched.map { it.position })
    }

    @Test fun cascadePrefersPathThenMetadataThenFilename() {
        val lib = listOf(
            t("exact/song.flac", "Different", artist = "Someone"),
            t("tags/other.flac", "Song", artist = "Band"),
            t("names/unique.flac", "Retagged", artist = "Band"),
        )
        val entries = listOf(
            ImportEntry(1, "exact/song.flac", "Song", "Band", "Album", 200_000),
            ImportEntry(2, "missing/unique.flac", "Song", "Band", "Album", 200_000),
            ImportEntry(3, "missing/unique.flac", "Old title", "Band", "Album", 200_000),
            ImportEntry(4, "elsewhere/unique.flac"),
        )
        val r = PlaylistImporter.match(entries, lib, root)
        assertEquals(listOf<Int?>(0, 1, null, 2), r.matches)
        assertEquals(
            listOf<ImportMatchKind?>(ImportMatchKind.Path, ImportMatchKind.Metadata, null, ImportMatchKind.Filename),
            r.kinds,
        )
        assertEquals("Old title", r.review.single().title)
        assertEquals(2, r.decisions[2].candidates.first().index)

        val sized = PlaylistImporter.match(listOf(ImportEntry(1, "missing/unique.flac", size = 1)), lib, root)
        assertEquals(listOf<ImportMatchKind?>(ImportMatchKind.Filename), sized.kinds)
    }

    @Test fun ambiguousAndConflictingEntriesAreReported() {
        val lib = listOf(
            t("A/01.flac", "Intro", "Same", "Same album"),
            t("B/01.flac", "Intro", "Same", "Same album"),
            t("C/duplicate.flac", "First"),
            t("D/duplicate.flac", "Second"),
            t("E/single.flac", "Single", "One artist"),
        )
        val entries = listOf(
            ImportEntry(1, "missing/x.flac", "Intro", "Same", "Same album", 200_000),
            ImportEntry(2, "missing/duplicate.flac"),
            ImportEntry(3, "missing/single.flac", "Unrelated", "Nobody", "Nowhere", 200_000),
            ImportEntry(4, "missing/none.flac"),
            ImportEntry(5, "C/duplicate.flac"),
            ImportEntry(6, "C/duplicate.flac"),
        )
        val r = PlaylistImporter.match(entries, lib, root)
        // Two copies of the same song are duplicates; different songs with the same filename need review.
        assertEquals(listOf<Int?>(0, null, null, null, 2, 2), r.matches)
        assertEquals(listOf(2, 3, 4), r.unmatched.map { it.position })
        assertEquals(listOf("missing/duplicate.flac", "missing/single.flac"), r.review.map { it.path })
        assertEquals("missing/none.flac", r.notFound.last().label)

        val reversed = PlaylistImporter.match(entries.take(4), lib.reversed(), root)
        assertEquals(listOf(2, 3, 4), reversed.unmatched.map { it.position })
        assertEquals("A", lib.reversed()[reversed.matches[0]!!].folder)
    }

    @Test fun parsesRelease11M3uFormats() {
        val lib = listOf(
            t("Kerry/Héllo.mp3", "Héllo", "Kerry", "Us Cracks", 211_400),
            t("Moved/renamed.flac", "Song, Part 2", "A - B", "Album", 180_000),
        )
        // Literal output of the 1.1.1 exporter: relative paths, #PLAYLIST and rounded #EXTINF.
        val release = "#EXTM3U\n#PLAYLIST:Night drive\n#EXTINF:211,Kerry - Héllo\n../Kerry/Héllo.mp3\n#EXTINF:180,A - B - Song, Part 2\n../Old/original.flac\n#EXTINF:-1,Missing - Track\n../Missing.mp3\n"
        for (charset in listOf(Charsets.UTF_8, Charsets.ISO_8859_1)) {
            val p = PlaylistImporter.parse(release.toByteArray(charset))
            assertEquals("Night drive", p.name)
            assertEquals(3, p.entries.size)
            assertEquals(211_000L, p.entries[0].durationMs)
            assertEquals("Kerry", p.entries[0].artist)
            assertEquals("Héllo", p.entries[0].title)
            val r = PlaylistImporter.match(p.entries, lib, root, "Playlists")
            assertEquals(listOf<Int?>(0, 1, null), r.matches)
            assertEquals(listOf<ImportMatchKind?>(ImportMatchKind.Path, ImportMatchKind.Metadata, null), r.kinds)
            assertEquals("Missing - Track", r.unmatched.single().label)
        }
        val plain = PlaylistImporter.parse(("/storage/emulated/0/Music/Kerry/Héllo.mp3\r\n").toByteArray(Charsets.ISO_8859_1))
        assertEquals(listOf(0), PlaylistImporter.match(plain.entries, lib, root).matched)
    }

    @Test fun parsesRelease11Json() {
        val release = """
            {
              "schema": "oniplayer.playlist/1",
              "name": "Night drive",
              "exported": "2026-12-11T20:47:00Z",
              "count": 2,
              "artwork": { "abc": { "mime": "image/jpeg", "base64": "AA==" } },
              "tracks": [
                { "title": "Héllo", "artist": "Kerry", "album": "Us Cracks", "albumArtist": "Kerry", "track": 1, "disc": 1, "durationMs": 211400, "path": "../Old/one.flac", "art": "abc" },
                { "title": "", "artist": "", "album": "", "albumArtist": "", "track": 0, "disc": 0, "durationMs": 0, "path": "../gone.flac", "art": null }
              ]
            }
        """.trimIndent()
        val p = PlaylistImporter.parse(release.toByteArray(Charsets.UTF_8))
        assertEquals("Night drive", p.name)
        assertEquals(2, p.entries.size)
        assertEquals("Us Cracks", p.entries[0].album)
        assertEquals(211_400L, p.entries[0].durationMs)
        val r = PlaylistImporter.match(p.entries, listOf(t("New/two.flac", "Héllo", "Kerry", "Us Cracks", 211_000)), root, "Playlists")
        assertEquals(listOf<Int?>(0, null), r.matches)
        assertEquals("../gone.flac", r.unmatched.single().label)
    }

    @Test fun everyExportFormatAndPathModeImports() {
        val lib = listOf(t("Samurai/a.flac", "Chippin' In", "Samurai", "Never Fade Away", 211_000))
        val exported = lib.map { ExportTrack(it.title, it.artist, it.album, it.albumArtist, it.trackNo, it.discNo, it.durationMs, "Samurai/a.flac") }
        for (format in ExportFormat.entries) for (mode in PathMode.entries) {
            val bytes = PlaylistExporter.render("Mix", exported, ExportOptions(format = format, paths = mode), ExportPlace(root, "Playlists")).bytes
            val p = PlaylistImporter.parse(bytes)
            assertEquals(format.name + " " + mode.name, listOf(0), PlaylistImporter.match(p.entries, lib, root, "Playlists").matched)
        }
    }
    @Test fun absoluteClassics129EntryPattern() {
        // Synthetic playlist with the same shape as the reported absolute_classics export.
        val extensions = List(85) { "flac" } + List(23) { "mp3" } + List(12) { "m4a" } + List(9) { "wav" }
        val special = mapOf(
            1 to Triple("Journey", "Any Way You Want It", "Library/Journey/Departure/Journey - Any Way you Want it - Departure"),
            2 to Triple("Simon & Garfunkel", "The Boxer", "Library/Simon & Garfunkel/Bridge (Remastered)/Simon & Garfunkel - The Boxer (Live)"),
            3 to Triple("Blue Öyster Cult", "(Don't Fear) The Reaper", "Library/Blue Öyster Cult/Agents Of Fortune/Blue Öyster Cult - (Don't Fear) The Reaper"),
        )
        val lib = extensions.mapIndexed { index, ext ->
            val n = index + 1
            val (artist, title, base) = special[n] ?: when {
                n <= 29 -> Triple("Artist & Friend", "Song ($n)", "Library/Artist & Friend/Album ($n)/Song & Mix ($n)")
                n <= 34 -> Triple("Sigur Rós", "Hoppípolla $n", "Library/Sigur Rós/Takk/Hoppípolla $n")
                else -> Triple("Artist $n", "Song $n", "Library/Artist $n/Album/Song $n")
            }
            val folderBase = if (n == 3 || n in 30..34) Normalizer.normalize(base, Normalizer.Form.NFD) else base
            t(folderBase + "." + ext, title, artist, "Album", (180 + n) * 1000L + 400)
        }
        val sb = StringBuilder("#EXTM3U\n#PLAYLIST:absolute_classics\n")
        lib.forEachIndexed { i, tr ->
            val path = Normalizer.normalize(tr.folder + "/" + tr.fileName, Normalizer.Form.NFC)
            sb.append("#EXTINF:").append(180 + i + 1).append(',').append(tr.artist).append(" - ").append(tr.title).append('\n')
            sb.append("/storage/emulated/0/Music/").append(path).append('\n')
        }
        val parsed = PlaylistImporter.parse(sb.toString().toByteArray(Charsets.UTF_8))
        assertEquals("absolute_classics", parsed.name)
        assertEquals(129, parsed.entries.size)
        assertEquals(181_000L, parsed.entries[0].durationMs)
        assertEquals("/storage/emulated/0/Music/Library/Journey/Departure/Journey - Any Way you Want it - Departure.flac", parsed.entries[0].path)
        assertEquals(mapOf("flac" to 85, "mp3" to 23, "m4a" to 12, "wav" to 9),
            parsed.entries.groupingBy { it.path.substringAfterLast('.') }.eachCount())
        parsed.entries.forEach { assertTrue(it.path, com.oni3xe.oniplayer.data.AudioFormats.isAudio(it.path.substringAfterLast('/'), null)) }

        // Both possible music roots in the dev installation.
        val full = PlaylistImporter.match(parsed.entries, lib, root)
        assertEquals((0 until 129).toList(), full.matched)
        assertTrue(full.kinds.all { it == ImportMatchKind.Path })
        val childLib = lib.map { it.copy(folder = it.folder.removePrefix("Library/")) }
        val child = PlaylistImporter.match(parsed.entries, childLib, root + "/Library")
        assertEquals((0 until 129).toList(), child.matched)

        // Reproduce the reported 8/129 result when the separate dev library contains only those tracks.
        val available = listOf(14, 17, 27, 46, 90, 96, 123, 127).map { it - 1 }
        val partialLib = available.map { lib[it] }
        val partial = PlaylistImporter.match(parsed.entries, partialLib, root)
        assertEquals((0 until 8).toList(), partial.matched)
        assertEquals(121, partial.unmatched.size)

        // Moved and renamed files: all formats recover through normalized artist + title.
        val moved = lib.mapIndexed { i, it ->
            it.copy(
                uri = "content://moved/" + i,
                folder = "Moved",
                fileName = "renamed-" + i + "." + it.fileName.substringAfterLast('.'),
                artist = it.artist.replace("&", "And").uppercase(),
                title = Normalizer.normalize(it.title.replace("&", "and").replace("(", "").replace(")", ""), Normalizer.Form.NFD),
                durationMs = parsed.entries[i].durationMs + 3_000,
            )
        }
        val fallback = PlaylistImporter.match(parsed.entries, moved, root)
        assertEquals((0 until 129).toList(), fallback.matched)
        assertTrue(fallback.kinds.all { it == ImportMatchKind.Metadata })

        // Changed tags: unique file names still recover every format.
        val retagged = lib.map { it.copy(uri = it.uri + "-moved", folder = "Moved", artist = "Changed") }
        val byFile = PlaylistImporter.match(parsed.entries.map { it.copy(size = 1) }, retagged, root)
        assertEquals(129, byFile.entries.size)
        assertEquals(0, byFile.notFound.size)
        byFile.decisions.forEachIndexed { i, d ->
            assertEquals("entry " + (i + 1), i, d.candidates.first().index)
        }
        val untagged = PlaylistImporter.match(parsed.entries.mapIndexed { i, e -> ImportEntry(i + 1, e.path, size = 1) }, retagged, root)
        assertEquals((0 until 129).toList(), untagged.matched)
        assertTrue(untagged.kinds.all { it == ImportMatchKind.Filename })
    }

}

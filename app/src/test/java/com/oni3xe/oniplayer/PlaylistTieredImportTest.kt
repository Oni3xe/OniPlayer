package com.oni3xe.oniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.export.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.text.Normalizer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class PlaylistTieredImportTest {
    private val root = "/storage/emulated/0/Music"

    private fun t(path: String, title: String, artist: String, album: String = "Album", ms: Long = 200_000, size: Long = 1000) = Track(
        uri = "content://test/" + path, title = title, artist = artist, album = album, albumArtist = "",
        trackNo = 1, discNo = 1, durationMs = ms,
        folder = path.substringBeforeLast('/', ""), fileName = path.substringAfterLast('/'), size = size, modified = 1,
    )

    @Test fun absoluteClassicsTieredFixture() {
        // Synthetic reconstruction: the reported playlist itself was not available.
        val extensions = List(85) { "flac" } + List(23) { "mp3" } + List(12) { "m4a" } + List(9) { "wav" }
        val named = mapOf(
            0 to Triple("Journey", "Any Way You Want It", "Journey/Departure"),
            13 to Triple("Bee Gees", "Stayin' Alive", "Bee Gees/Saturday Night Fever"),
            16 to Triple("Genesis", "Land of Confusion", "Genesis/Invisible Touch"),
            20 to Triple("Blue Öyster Cult", "(Don't Fear) The Reaper", "Blue Öyster Cult/Agents Of Fortune"),
            21 to Triple("Simon & Garfunkel", "The Boxer", "Simon & Garfunkel/Bridge Over Troubled Water (Remastered)"),
        )
        val library = ArrayList<Track>()
        val identities = HashMap<String, TrackIdentity>()
        val expected = ArrayList<String>()
        val exported = ArrayList<ExportTrack>()
        val legacy = StringBuilder("#EXTM3U\n#PLAYLIST:absolute_classics\n")

        for (i in 0 until 129) {
            val n = i + 1
            val (artist, title, folder) = named[i] ?: when (i) {
                in 1..29 -> Triple("Artist & Friend $n", "Song ($n)", "Artist & Friend $n/Album ($n)")
                in 30..34 -> Triple("Sigur Rós", "Hoppípolla 'n' Dreams $n", "Sigur Rós/Takk $n")
                else -> {
                    val letters = "bcdfghjklmnpqrstvwxyz"
                    val word = (0 until 4).joinToString("") { k ->
                        val v = ((i + 1) * (37 + 22 * k) + 11 * k * k) % 97
                        letters[(v + k) % letters.length].toString() + "aeiou"[(v / 7 + k) % 5]
                    }
                    Triple(word + " Orchestra", word + " Song $n", word + " Orchestra/" + word + " Album")
                }
            }
            val ext = extensions[i]
            val suffix = if (i == 0) " - Departure" else ""
            val rel = "Library/" + folder + "/" + artist + " - " + title + suffix + "." + ext
            val src = t(rel, title, artist, "Album $n", (180 + n) * 1000L, 10_000L + n)
            val mbid = "00000000-0000-0000-0000-" + n.toString().padStart(12, '0')
            val mode = i % 7
            var local = src.copy(uri = "content://local/" + i)
            when (mode) {
                0 -> local = local.copy(folder = Normalizer.normalize(local.folder, Normalizer.Form.NFD))
                1 -> Unit
                2 -> local = local.copy(folder = "Renamed", fileName = "id-" + i + "." + ext, title = title + " Bonus", artist = artist)
                3 -> local = local.copy(folder = "Sorted", title = "Another title $n", artist = "<unknown>")
                4 -> local = local.copy(
                    folder = "Moved", fileName = "moved-" + i + "." + ext, size = 99,
                    artist = "The " + artist.replace("&", "and").uppercase(),
                    title = title.lowercase().replace("'", "’").replace("ö", "o") + " (Remastered)",
                    durationMs = src.durationMs + 2500,
                )
                5 -> local = local.copy(folder = "Duplicate", fileName = "local-" + i + "." + ext, size = 77)
                6 -> local = local.copy(folder = "Fuzzy", fileName = "fuzzy-" + i + "." + ext, size = 55, title = title + " Tonight")
            }
            library += local
            identities[local.uri] = TrackIdentity(
                mbids = if (mode == 2) listOf(mbid) else emptyList(),
                bitDepth = if (ext == "flac" || ext == "wav") 16 else 0,
                sampleRate = 44100, bitrate = 320000,
            )
            expected += local.uri

            if (mode == 5) {
                val other = if (ext == "flac") "mp3" else "flac"
                val dup = local.copy(uri = "content://duplicate/" + i, folder = "OtherFormat", fileName = "alternate-" + i + "." + other, size = 123)
                library += dup
                identities[dup.uri] = TrackIdentity(bitDepth = if (other == "flac") 24 else 0, sampleRate = 96000, bitrate = 128000)
            }

            val prefix = when (mode) {
                0 -> "/storage/emulated/0/Music/"
                1 -> if (i % 2 == 0) "/sdcard/Music/" else "/storage/1A2B-3C4D/Music/"
                else -> "/Volumes/OtherDevice/Music/"
            }
            legacy.append("#EXTINF:").append(180 + n).append(',').append(artist).append(" - ").append(title).append('\n')
            legacy.append(prefix).append(Normalizer.normalize(rel, Normalizer.Form.NFC)).append('\n')
            exported += ExportTrack(src.title, src.artist, src.album, "", 1, 1, src.durationMs, rel,
                size = src.size, mbid = if (mode == 2) mbid else "")
        }

        fun verify(label: String, entries: List<ImportEntry>): ImportResult {
            val r = PlaylistImporter.match(entries, library, root, identity = { identities[library[it].uri] ?: TrackIdentity() })
            var falseMatches = 0
            r.matches.forEachIndexed { i, m ->
                if (m != null && library[m].uri != expected[i]) {
                    falseMatches++
                    println("FALSE " + label + " #" + (i + 1) + " " + entries[i].label + " -> " + library[m].uri + " expected " + expected[i])
                }
            }
            println("FIXTURE " + label + ": total=" + entries.size + " matched=" + r.matched.size +
                " review=" + r.review.size + " notFound=" + r.notFound.size + " false=" + falseMatches)
            r.notFound.forEach { println("NOTFOUND " + label + " #" + it.position + " " + it.label) }
            assertEquals(129, entries.size)
            assertEquals(label + " false matches", 0, falseMatches)
            assertEquals(label + " not found: " + r.notFound.joinToString { it.label }, 0, r.notFound.size)
            r.decisions.forEachIndexed { i, d ->
                assertTrue(d.candidates.size <= 3)
                assertTrue(d.candidates.first().score in 1..100)
                if (d.confidence == ImportConfidence.Medium) {



                    assertTrue(label + " review #" + (i + 1), d.candidates.any { library[it.index].uri == expected[i] })
                }
            }
            return r
        }

        verify("legacy", PlaylistImporter.parse(legacy.toString()).entries)
        val bytes = PlaylistExporter.render(
            "absolute_classics", exported,
            ExportOptions(format = ExportFormat.M3U8, paths = PathMode.ABSOLUTE, extended = true),
            ExportPlace("/storage/9F9F-0000/Music", null),
        ).bytes
        val result = verify("extended", PlaylistImporter.parse(bytes).entries)
        assertTrue(result.summary, result.matched.size >= 100)
    }

    @Test fun tiersAreTriedInOrder() {
        val lib = listOf(
            t("Exact/a.flac", "Exact", "One"),
            t("Id/b.flac", "Identifier", "Two"),
            t("Size/c.mp3", "Size title", "Three", size = 4321),
            t("Meta/d.wav", "Meta title", "Four"),
        )
        val ids = mapOf(lib[1].uri to TrackIdentity(mbids = listOf("mb-2"), isrc = "USABC1234567"))
        val entries = listOf(
            ImportEntry(1, "/sdcard/Music/Exact/a.flac", mbids = listOf("mb-2")),
            ImportEntry(2, "/storage/ABCD-1234/Music/Exact/a.flac"),
            ImportEntry(3, "missing/x.flac", mbids = listOf("mb-2")),
            ImportEntry(4, "missing/y.flac", isrc = "US-ABC-12-34567"),
            ImportEntry(5, "missing/c.mp3", size = 4321),
            ImportEntry(6, "missing/Four - Meta title (2011 Remaster).flac"),
        )
        // The first entry has a conflicting ID; without a conflict the exact path must win.
        val r = PlaylistImporter.match(
            listOf(entries[0].copy(mbids = emptyList())) + entries.drop(1),
            lib, root, identity = { ids[lib[it].uri] ?: TrackIdentity() },
        )
        assertEquals(listOf<Int?>(0, 0, 1, 1, 2, 3), r.matches)
        assertEquals(
            listOf(ImportMatchKind.Path, ImportMatchKind.RelativePath, ImportMatchKind.StrongId,
                ImportMatchKind.StrongId, ImportMatchKind.Filename, ImportMatchKind.Metadata),
            r.kinds,
        )
    }

    @Test fun normalizesSuffixesAmpersandsApostrophesAndArticles() {
        assertEquals("beatles", PlaylistImporter.normalizeSong("The Beatles"))
        assertEquals("simon and garfunkel", PlaylistImporter.normalizeSong("Simon & Garfunkel"))
        assertEquals("oyster cult", PlaylistImporter.normalizeSong("Öyster Cult"))
        for (v in listOf("Don’t Stop (Remastered)", "Don't Stop (606 Version)", "Don‘t Stop feat. Someone", "Don’t Stop (ft. Someone)")) {
            assertEquals(v, "dont stop", PlaylistImporter.normalizeSong(v))
        }
        val backtick = Char(96).toString()
        assertEquals("dont stop", PlaylistImporter.normalizeSong("Don" + backtick + "t Stop [ft. Someone]"))
        assertEquals("dont stop live", PlaylistImporter.normalizeSong("Don't Stop (Live)"))
    }

    @Test fun duplicatesPreferExportedFormatThenQuality() {
        val mp3 = t("copies/song.mp3", "Same Song", "Band", size = 10)
        val flac16 = t("copies/song16.flac", "Same Song", "Band", size = 20)
        val flac24 = t("copies/song24.flac", "Same Song", "Band", size = 30)
        val wav = t("copies/song.wav", "Same Song", "Band", size = 40)
        val lib = listOf(mp3, flac16, flac24, wav)
        val ids = mapOf(
            mp3.uri to TrackIdentity(bitrate = 320000),
            flac16.uri to TrackIdentity(bitDepth = 16, sampleRate = 44100),
            flac24.uri to TrackIdentity(bitDepth = 24, sampleRate = 96000),
            wav.uri to TrackIdentity(bitDepth = 24, sampleRate = 48000),
        )
        fun match(p: String) = PlaylistImporter.match(
            listOf(ImportEntry(1, p, "Same Song", "Band", "Compilation", 200_000)),
            lib, root, identity = { ids.getValue(lib[it].uri) },
        )
        assertEquals(listOf<Int?>(0), match("old/a.mp3").matches)
        assertEquals(listOf<Int?>(2), match("old/a.flac").matches)
        assertEquals(listOf<Int?>(2), match("old/a.m4a").matches)
        val exact = PlaylistImporter.match(listOf(ImportEntry(1, "copies/song16.flac")), lib, root)
        assertEquals(listOf<Int?>(1), exact.matches)
    }

    @Test fun similarButDifferentSongsAreNeverAutoAccepted() {
        val lib = listOf(
            t("A/hello.flac", "Hello", "Adele"),
            t("B/part2.flac", "Paradise City Part 2", "Guns N' Roses"),
            t("C/live.flac", "Dream On (Live)", "Aerosmith"),
            t("D/cover.flac", "Hurt", "Johnny Cash"),
            t("E/long.flac", "Bohemian Rhapsody", "Queen", ms = 360_000),
        )
        val entries = listOf(
            ImportEntry(1, "missing/1.flac", "Hello", "Lionel Richie", durationMs = 200_000),
            ImportEntry(2, "missing/2.flac", "Paradise City Part 1", "Guns N' Roses", durationMs = 200_000),
            ImportEntry(3, "missing/3.flac", "Dream On", "Aerosmith", durationMs = 200_000),
            ImportEntry(4, "missing/4.flac", "Hurt", "Nine Inch Nails", durationMs = 200_000),
            ImportEntry(5, "missing/5.flac", "Bohemian Rhapsody", "Queen", durationMs = 200_000),
            ImportEntry(6, "missing/6.flac", "Completely Different", "Nobody", durationMs = 200_000),
        )
        val r = PlaylistImporter.match(entries, lib, root)
        assertEquals(r.decisions.toString(), List<Int?>(entries.size) { null }, r.matches)
        assertEquals(ImportConfidence.None, r.decisions.last().confidence)
        r.decisions.forEach { assertTrue(it.candidates.size <= 3) }
        assertTrue(r.summary, r.summary.startsWith("0 matched, "))
    }

    @Test fun fuzzyMatchAndConflictingIdentifiers() {
        val lib = listOf(t("new/x.flac", "Land of Confusion", "Genesis"))
        val fuzzy = PlaylistImporter.match(
            listOf(ImportEntry(1, "old/y.flac", "Land of Confuson", "Genesis", durationMs = 200_000)),
            lib, root,
        )
        assertEquals(listOf<Int?>(0), fuzzy.matches)
        assertEquals(ImportMatchKind.Fuzzy, fuzzy.kinds.single())

        val conflict = PlaylistImporter.match(
            listOf(ImportEntry(1, "old/y.flac", "Land of Confusion", "Genesis", durationMs = 200_000, mbids = listOf("one"))),
            lib, root, identity = { TrackIdentity(mbids = listOf("two")) },
        )
        assertEquals(listOf<Int?>(null), conflict.matches)
        assertEquals(ImportConfidence.Medium, conflict.decisions.single().confidence)
    }

    @Test fun selfDescribingExportsRoundTripAndRemainStandardM3u() {
        val e = ExportTrack(
            "Stayin' Alive", "Bee Gees", "佐藤 & Friends", "", 1, 1, 245_678,
            "Library/Bee Gees/Saturday Night Fever/Stayin' Alive 日本.flac",
            size = 987654, mbid = "mbid-1", isrc = "USRH17700001",
        )
        for (format in ExportFormat.entries) {
            val out = PlaylistExporter.render(
                "Mix", listOf(e), ExportOptions(format = format, paths = PathMode.ABSOLUTE, extended = true),
                ExportPlace(root, null),
            )
            val p = PlaylistImporter.parse(out.bytes).entries.single()
            assertEquals(format.name, e.album, p.album)
            assertEquals(format.name, e.durationMs, p.durationMs)
            assertEquals(format.name, e.size, p.size)
            assertEquals(format.name, e.path, p.relativePath)
            assertEquals(format.name, listOf(e.mbid), p.mbids)
            assertEquals(format.name, e.isrc, p.isrc)
            if (format != ExportFormat.JSON) {
                assertTrue(out.text.startsWith("#EXTM3U\n"))
                assertTrue(out.text.contains("#EXTALB:"))
                assertTrue(out.text.contains("#EXT-ONI-SIZE:987654"))
                assertEquals(1, M3uParser.entries(out.text).size)
            }
        }
    }

    @Test fun readsFlacIdentifiersAndQuality() {
        val out = ByteArrayOutputStream()
        val comments = listOf("MUSICBRAINZ_TRACKID=abc-123", "ISRC=USABC1234567")
        val body = ByteArrayOutputStream()
        fun add(n: Int) { body.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()) }
        add(0); add(comments.size)
        comments.forEach { c -> val b = c.toByteArray(); add(b.size); body.write(b) }

        out.write("fLaC".toByteArray())
        out.write(byteArrayOf(0, 0, 0, 34))
        val info = ByteArray(34)
        val packed = (96000L shl 44) or (1L shl 41) or (23L shl 36)
        ByteBuffer.wrap(info).putLong(10, packed)
        out.write(info)
        val vb = body.toByteArray()
        out.write(byteArrayOf(0x84.toByte(), (vb.size shr 16).toByte(), (vb.size shr 8).toByte(), vb.size.toByte()))
        out.write(vb)

        val f = Files.createTempFile("oni-id", ".flac")
        try {
            Files.write(f, out.toByteArray())
            FileChannel.open(f, StandardOpenOption.READ).use { ch ->
                val id = AudioIdentityParser.parse(ch)
                assertEquals(listOf("abc-123"), id.mbids)
                assertEquals("USABC1234567", id.isrc)
                assertEquals(96000, id.sampleRate)
                assertEquals(24, id.bitDepth)
                assertEquals(true, id.lossless)
            }
        } finally {
            Files.deleteIfExists(f)
        }
    }
}

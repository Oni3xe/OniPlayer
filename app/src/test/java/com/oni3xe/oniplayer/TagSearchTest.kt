package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.AudioFormats
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.RawTags
import com.oni3xe.oniplayer.data.SearchMatchField
import com.oni3xe.oniplayer.data.TagRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagSearchTest {

    private val tracks = listOf(
        track("Chippin' In", "Samurai", "Never Fade Away", 1, folder = "Samurai").copy(
            genre = "Cyberpunk Rock",
            year = "2020",
            composer = "Refused",
        ),
        track("Major Crimes", "HEALTH", "Night City Radio", 3, folder = "Radio", albumArtist = "Various Artists").copy(
            genre = "Industrial",
            year = "2020",
            composer = "Jake Duzsik",
        ),
        track("Nocturne", "Chopin", "Nocturnes", 1, folder = "Classical", albumArtist = "Arthur Rubinstein").copy(
            genre = "Classical",
            year = "1965",
            composer = "Frederic Chopin",
        ),
    )

    private val lib = Library(tracks)

    @Test
    fun searchMatchesGenreAndGroupsByGenre() {
        val r = lib.search("industrial")
        assertEquals(listOf("Major Crimes"), r.songs.map { it.title })
        assertEquals(1, r.tagGroups.size)
        assertEquals(SearchMatchField.Genre, r.tagGroups.single().field)
        assertEquals(listOf("Major Crimes"), r.tagGroups.single().tracks.map { it.title })
        assertEquals(listOf(SearchMatchField.Genre), r.songHits.single().matchedBy)
    }

    @Test
    fun searchMatchesAlbumArtistYearAndComposer() {
        val aa = lib.search("Rubinstein")
        assertEquals(listOf("Nocturne"), aa.songs.map { it.title })
        assertEquals(listOf(SearchMatchField.AlbumArtist), aa.tagGroups.map { it.field })

        val yr = lib.search("2020")
        assertEquals(listOf("Chippin' In", "Major Crimes"), yr.songs.map { it.title })
        assertEquals(listOf(SearchMatchField.Year), yr.tagGroups.map { it.field })

        val comp = lib.search("Refused")
        assertEquals(listOf("Chippin' In"), comp.songs.map { it.title })
        assertEquals(listOf(SearchMatchField.Composer), comp.tagGroups.map { it.field })
    }

    @Test
    fun multiFieldMatchLabelsAllMatchedFields() {
        val r = lib.search("Chopin")
        val hit = r.songHits.single()
        assertEquals("Nocturne", hit.track.title)
        assertTrue(SearchMatchField.Artist in hit.matchedBy)
        assertTrue(SearchMatchField.Composer in hit.matchedBy)
    }

    @Test
    fun tagRulesExtractsFourDigitYearAndAudioFormatsIncludesAlac() {
        assertEquals("2020", TagRules.year("2020-05-14"))
        assertEquals("1999", TagRules.year(" 1999 "))
        assertEquals("", TagRules.year("   "))

        val t = TagRules.toTrack(
            RawTags(title = "Song", genre = "Synthwave", year = "2023-01-01", composer = "Vangelis"),
            uri = "content://t/1.alac",
            fileName = "1.alac",
            folder = "",
            size = 100,
            modified = 1,
        )
        assertEquals("Synthwave", t.genre)
        assertEquals("2023", t.year)
        assertEquals("Vangelis", t.composer)

        assertTrue(AudioFormats.isAudio("track.alac", null))
        assertTrue(AudioFormats.isAudio("track.flac", null))
        assertTrue(AudioFormats.isAudio("track.m4a", null))
        assertTrue(AudioFormats.isAudio("track.aiff", null))
    }
}

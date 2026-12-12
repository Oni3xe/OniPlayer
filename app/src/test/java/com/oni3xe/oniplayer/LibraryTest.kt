package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private val lib = Library(FAKE_TRACKS)

    @Test
    fun searchIsGroupedByType() {
        val r = lib.search("samurai")
        assertEquals(listOf("Samurai"), r.artists.map { it.name })
        assertTrue(r.albums.isEmpty())
        assertEquals(3, r.songs.size)

        val radio = lib.search("radio")
        assertTrue(radio.artists.isEmpty())
        assertEquals(listOf("Night City Radio"), radio.albums.map { it.title })
        assertEquals(3, radio.songs.size)

        val health = lib.search("HeAlTh")
        assertEquals(listOf("Various"), health.artists.map { it.name })
        assertEquals(listOf("Major Crimes"), health.songs.map { it.title })

        assertTrue(lib.search("   ").isEmpty)
        assertTrue(lib.search("zzz").isEmpty)
    }

    @Test
    fun albumsSortByDiscThenTrack() {
        val album = lib.albums.first { it.title == "Us Cracks" }
        assertEquals(listOf("Kill Kill", "Bait"), album.tracks.map { it.title })
        val nfa = lib.albums.first { it.title == "Never Fade Away" }
        assertEquals(listOf(1, 2, 3), nfa.tracks.map { it.trackNo })
    }

    @Test
    fun artistsGroupOnAlbumArtistAndSongsAreAlphabetical() {
        assertEquals(listOf("Kerry Eurodyne", "Samurai", "Unknown", "Various"), lib.artists.map { it.name })
        assertEquals(lib.songs.map { it.title.lowercase() }.sorted(), lib.songs.map { it.title.lowercase() })
    }

    @Test
    fun foldersMirrorTheTree() {
        val root = lib.folder("")
        assertEquals(listOf("Kerry", "Radio", "Samurai"), root.folders)
        assertEquals(listOf("untitled-take-4"), root.tracks.map { it.title })
        assertEquals(listOf("Never Fade Away"), lib.folder("Samurai").folders)
        assertTrue(lib.folder("Samurai").tracks.isEmpty())
        assertEquals(3, lib.folder("Samurai/Never Fade Away").tracks.size)
    }
}

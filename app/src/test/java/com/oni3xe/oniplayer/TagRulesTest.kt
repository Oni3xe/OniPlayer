package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.RawTags
import com.oni3xe.oniplayer.data.TagRules
import org.junit.Assert.assertEquals
import org.junit.Test

class TagRulesTest {
    private fun track(raw: RawTags, name: String = "01 - Night City.flac") = TagRules.toTrack(raw, "content://x/1", name, "Rock/Samurai", 10, 20)

    @Test
    fun untaggedFileFallsBackToFileNameAndUnknown() {
        val t = track(RawTags())
        assertEquals("01 - Night City", t.title)
        assertEquals(TagRules.UNKNOWN, t.artist)
        assertEquals(TagRules.UNKNOWN, t.album)
        assertEquals("", t.albumArtist)
        assertEquals(0, t.trackNo)
        assertEquals(0, t.discNo)
        assertEquals(0L, t.durationMs)
        assertEquals("Rock/Samurai", t.folder)
    }

    @Test
    fun blankTagsCountAsMissing() {
        val t = track(RawTags(title = "  ", artist = "", album = "\t", albumArtist = " "))
        assertEquals("01 - Night City", t.title)
        assertEquals("Unknown", t.artist)
        assertEquals("Unknown", t.album)
    }

    @Test
    fun taggedValuesAreTrimmedAndNumbersParsed() {
        val t = track(RawTags("Chippin' In ", " Samurai", "Never Fade Away", "SAMURAI", "3/12", " 2 ", 201_000))
        assertEquals("Chippin' In", t.title)
        assertEquals("Samurai", t.artist)
        assertEquals("SAMURAI", t.albumArtist)
        assertEquals("SAMURAI", t.groupArtist)
        assertEquals(3, t.trackNo)
        assertEquals(2, t.discNo)
        assertEquals(201_000L, t.durationMs)
    }

    @Test
    fun titleFromFileEdgeCases() {
        assertEquals("song", TagRules.titleFromFile("song.mp3"))
        assertEquals("a.b", TagRules.titleFromFile("a.b.opus"))
        assertEquals("noext", TagRules.titleFromFile("noext"))
        assertEquals(".hidden", TagRules.titleFromFile(".hidden"))
        assertEquals(0, TagRules.number("x/12"))
        assertEquals(0, TagRules.number("-1"))
        assertEquals(0, TagRules.number(null))
    }
}

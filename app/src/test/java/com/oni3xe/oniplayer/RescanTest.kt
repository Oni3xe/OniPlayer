package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.AudioFormats
import com.oni3xe.oniplayer.data.FileStamp
import com.oni3xe.oniplayer.data.Rescan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescanTest {
    @Test
    fun planAddsNewRemovesMissingUpdatesChanged() {
        val existing = listOf(FileStamp("a", 1, 1), FileStamp("b", 2, 2), FileStamp("c", 3, 3), FileStamp("d", 4, 4))
        val found = listOf(FileStamp("a", 1, 1), FileStamp("b", 9, 2), FileStamp("c", 3, 7), FileStamp("e", 5, 5))
        val plan = Rescan.plan(existing, found)
        assertEquals(listOf("e"), plan.add)
        assertEquals(setOf("b", "c"), plan.update.toSet())
        assertEquals(listOf("d"), plan.remove)
    }

    @Test
    fun firstScanAddsEverything() {
        val plan = Rescan.plan(emptyList(), listOf(FileStamp("a", 1, 1)))
        assertEquals(listOf("a"), plan.add)
        assertTrue(plan.update.isEmpty() && plan.remove.isEmpty())
    }

    @Test
    fun nativeFormatsOnly() {
        listOf("a.flac", "b.MP3", "c.m4a", "d.aac", "e.ogg", "f.opus", "g.wav", "h.oga").forEach { assertTrue(it, AudioFormats.isAudio(it, null)) }
        listOf("cover.jpg", "notes.txt", "a.wma", "b.ape", "c.mid").forEach { assertFalse(it, AudioFormats.isAudio(it, "audio/x-ms-wma")) }
        assertTrue(AudioFormats.isAudio("noext", "audio/flac"))
        assertFalse(AudioFormats.isAudio("noext", "image/png"))
    }
}

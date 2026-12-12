package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.ui.Nav
import com.oni3xe.oniplayer.ui.Pane
import com.oni3xe.oniplayer.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Command Strip route rules: pane <-> screen mapping, selecting panes and Back. */
class NavTest {
    @Test fun everyPaneRoundTripsThroughItsRoot() {
        Pane.entries.forEach { assertEquals(it, Nav.paneOf(Nav.root(it))) }
        assertEquals(listOf("01", "02", "03", "04", "05"), Pane.entries.map { it.number })
        assertEquals(Pane.Library, Nav.paneOf(Screen.Settings))
        assertNull(Nav.paneOf(Screen.AlbumScreen("k")))
        assertNull(Nav.paneOf(Screen.PlaylistScreen(1)))
        assertNull(Nav.paneOf(Screen.TagEditor("u")))
        assertNull(Nav.paneOf(Screen.Search))
    }

    @Test fun panesAreFlat() {
        assertEquals(listOf(Screen.Playlists), Nav.select(listOf(Screen.Browse), Pane.Lists))
        assertEquals(listOf(Screen.Queue), Nav.select(listOf(Screen.Browse, Screen.Settings), Pane.Queue))
        assertEquals(listOf(Screen.Browse), Nav.select(listOf(Screen.Eq), Pane.Library))
        val same = listOf(Screen.Browse, Screen.Settings)
        assertEquals("re-selecting the current pane keeps Settings", same, Nav.select(same, Pane.Library))
        assertEquals(listOf(Screen.NowPlaying), Nav.select(emptyList(), Pane.Now))
    }

    @Test fun fromADetailPageThePaneIsPushed() {
        val album = listOf(Screen.Browse, Screen.AlbumScreen("k"))
        assertEquals(album + Screen.NowPlaying, Nav.select(album, Pane.Now))
        assertEquals(listOf(Screen.Queue), Nav.select(album + Screen.NowPlaying, Pane.Queue))
    }

    @Test fun backPopsThenGoesHomeThenAsksToLeave() {
        val detail = listOf(Screen.Browse, Screen.AlbumScreen("k"), Screen.NowPlaying)
        assertEquals(Nav.Back.Pop, Nav.back(detail, hasPlayback = true))
        // Flat panes: Back goes to the home pane. Home is Now while something is queued, else Library.
        assertEquals(Nav.Back.To(listOf(Screen.NowPlaying)), Nav.back(listOf(Screen.Queue), hasPlayback = true))
        assertEquals(Nav.Back.To(listOf(Screen.NowPlaying)), Nav.back(listOf(Screen.Browse), hasPlayback = true))
        assertEquals(Nav.Back.To(listOf(Screen.Browse)), Nav.back(listOf(Screen.Queue), hasPlayback = false))
        assertEquals(Nav.Back.ConfirmExit, Nav.back(listOf(Screen.NowPlaying), hasPlayback = true))
        assertEquals(Nav.Back.ConfirmExit, Nav.back(listOf(Screen.Browse), hasPlayback = false))
    }
}

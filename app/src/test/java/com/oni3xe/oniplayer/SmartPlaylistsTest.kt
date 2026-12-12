package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.data.PlayCountRule
import com.oni3xe.oniplayer.data.SmartList
import com.oni3xe.oniplayer.data.SmartPlaylists
import com.oni3xe.oniplayer.data.TrackStats
import com.oni3xe.oniplayer.ui.ListFilter
import com.oni3xe.oniplayer.ui.ListSort
import com.oni3xe.oniplayer.ui.OniExtras
import com.oni3xe.oniplayer.ui.PlaylistView
import com.oni3xe.oniplayer.ui.ageLabel
import com.oni3xe.oniplayer.ui.listSummaries
import com.oni3xe.oniplayer.ui.visibleLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Smart playlists (Most Played, Recently Added), the play-count rule and the Playlists page order. */
class SmartPlaylistsTest {
    private val t = FAKE_TRACKS
    private fun s(i: Int, plays: Int = 0, last: Long = 0, added: Long = 0) = t[i].uri to TrackStats(t[i].uri, plays, last, added)

    @Test fun mostPlayedOrdersByPlaysThenRecency() {
        val stats = mapOf(s(0, 3, 10), s(1, 5, 1), s(2, 3, 20), s(3, 0, 99))
        assertEquals(listOf(t[1], t[2], t[0]), SmartPlaylists.mostPlayed(t, stats))
        assertEquals(listOf(t[1]), SmartPlaylists.mostPlayed(t, stats, limit = 1))
        assertTrue(SmartPlaylists.mostPlayed(t, emptyMap()).isEmpty())
    }

    @Test fun recentlyAddedUsesScanDateThenFileTime() {
        val stats = mapOf(s(4, added = 500), s(5, added = 900))
        val r = SmartPlaylists.recentlyAdded(t, stats)
        assertEquals(listOf(t[5], t[4]), r.take(2))
        assertEquals(t.size, r.size)
        assertEquals(1L, SmartPlaylists.addedAt(t[0], TrackStats(t[0].uri, addedAt = 0)))
        assertEquals(SmartPlaylists.LIMIT, SmartPlaylists.recentlyAdded(List(80) { track("x" + it, "a", "b") }, emptyMap()).size)
    }

    @Test fun smartIdsAreNegativeAndResolve() {
        SmartList.entries.forEach { assertTrue(it.id < 0); assertEquals(it, SmartList.byId(it.id)) }
        assertEquals(null, SmartList.byId(1))
    }

    @Test fun playCountNeedsHalfTheTrackOrThirtySeconds() {
        assertEquals(30_000L, PlayCountRule.threshold(240_000))
        assertEquals(10_000L, PlayCountRule.threshold(20_000))
        assertEquals(30_000L, PlayCountRule.threshold(0))
        assertFalse(PlayCountRule.counts(29_999, 240_000))
        assertTrue(PlayCountRule.counts(30_000, 240_000))
        assertTrue(PlayCountRule.counts(10_000, 20_000))
    }

    @Test fun playlistsPageFiltersSortsAndPins() {
        val lib = Library(t)
        val pls = listOf(
            PlaylistView(Playlist(1, "Alpha", editedAt = 100), listOf(PlaylistItem(1, 1, t[0].uri, 0))),
            PlaylistView(Playlist(2, "Bravo", editedAt = 300), emptyList()),
            PlaylistView(Playlist(3, "Charlie", editedAt = 200, pinned = true), emptyList()),
        )
        val all = listSummaries(pls, lib, OniExtras(stats = mapOf(s(1, 2))))
        assertEquals(5, all.size)
        assertEquals(listOf(t[1]), all.first { it.smart == SmartList.MostPlayed }.tracks)
        assertEquals(listOf("Charlie", "Bravo", "Most Played", "Alpha", "Recently Added"), visibleLists(all, ListFilter.All, ListSort.Recent).map { it.name })
        assertEquals(listOf("Charlie", "Alpha", "Bravo", "Most Played", "Recently Added"), visibleLists(all, ListFilter.All, ListSort.Name).map { it.name })
        assertEquals(listOf("Most Played", "Recently Added"), visibleLists(all, ListFilter.Smart, ListSort.Name).map { it.name })
        assertEquals(listOf("Charlie"), visibleLists(all, ListFilter.Pinned, ListSort.Recent).map { it.name })
        assertEquals(3, visibleLists(all, ListFilter.Mine, ListSort.Recent).size)
    }

    @Test fun ageLabels() {
        val now = 1_000_000_000_000L
        val h = 3_600_000L
        assertEquals("-", ageLabel(now, 0))
        assertEquals("NOW", ageLabel(now, now - 10 * 60_000))
        assertEquals("5H", ageLabel(now, now - 5 * h))
        assertEquals("2D", ageLabel(now, now - 50 * h))
        assertEquals("3W", ageLabel(now, now - 22 * 24 * h))
        assertEquals("4M", ageLabel(now, now - 125 * 24 * h))
        assertEquals("2Y", ageLabel(now, now - 800 * 24 * h))
    }
}

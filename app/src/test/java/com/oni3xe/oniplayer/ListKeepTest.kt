package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.Nav
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.Pane
import com.oni3xe.oniplayer.ui.PlaylistView
import com.oni3xe.oniplayer.ui.Tab
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lists and the Library (Home) pane come back as they were: after scrolling a list, leaving for another pane and
 * coming back, the list is still scrolled to the same place, and the Library keeps its sub-tab's position too.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class ListKeepTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val tracks = (1..80).map { track("Song %03d".format(it), "Artist %02d".format(it % 20), "Album %02d".format(it % 30), folder = "F") }
    private val lib = Library(tracks)
    private val playlists = (1..40).map { i ->
        PlaylistView(Playlist(i.toLong(), "List %02d".format(i)), tracks.take(3).mapIndexed { j, t -> PlaylistItem((i * 10 + j).toLong(), i.toLong(), t.uri, j) })
    }
    private val ui = mutableStateOf(AppUi(stack = listOf(Nav.root(Pane.Library)), tab = Tab.Songs))
    private val actions = object : OniActions {
        override fun selectPane(pane: Pane) { ui.value = ui.value.copy(stack = Nav.select(ui.value.stack, pane)) }
    }

    private fun start() {
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    OniContent(ui.value, lib, playlists, com.oni3xe.oniplayer.ui.PlayerUi(), null, hasRoot = true, a = actions)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun tap(p: Pane) { rule.onNodeWithContentDescription(p.segment).performClick(); rule.waitForIdle() }
    /** The vertical list: the scrollable with the most items (a tab row may scroll sideways too). */
    private fun scrollTo(index: Int) {
        val nodes = rule.onAllNodes(hasScrollAction())
        val all = nodes.fetchSemanticsNodes()
        val best = all.indices.maxBy { if (all[it].config.contains(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)) all[it].config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].maxValue() else -1f }
        nodes[best].performScrollToIndex(index)
        rule.waitForIdle()
    }

    @Test fun librarySongsKeepTheirPlaceAcrossPaneSwitches() {
        start()
        assertTrue(shown("Song 001"))
        scrollTo(50)
        assertTrue("scrolled", !shown("Song 001"))
        tap(Pane.Now)
        tap(Pane.Lists)
        tap(Pane.Library)
        assertTrue("Library songs jumped back to the top", !shown("Song 001"))
    }

    @Test fun listsKeepTheirPlaceAcrossPaneSwitches() {
        start()
        tap(Pane.Lists)
        assertTrue(shown("List 01"))
        scrollTo(30)
        assertTrue("scrolled", !shown("List 01"))
        tap(Pane.Eq)
        tap(Pane.Now)
        tap(Pane.Lists)
        assertTrue("Lists jumped back to the top", !shown("List 01"))
    }
}

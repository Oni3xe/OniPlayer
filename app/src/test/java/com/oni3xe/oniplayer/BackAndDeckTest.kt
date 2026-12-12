package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.Dialog
import com.oni3xe.oniplayer.ui.HudDeckTransition
import com.oni3xe.oniplayer.ui.Nav
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.OniExtras
import com.oni3xe.oniplayer.ui.Pane
import com.oni3xe.oniplayer.ui.PlayerUi
import com.oni3xe.oniplayer.ui.PlaylistView
import com.oni3xe.oniplayer.ui.Screen
import com.oni3xe.oniplayer.ui.afterBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** System Back (pop, home pane, exit prompt) and the deck bar that persists across pane transitions. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class BackAndDeckTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val lib = Library(FAKE_TRACKS)
    private val first = lib.songs.first()
    private val player = PlayerUi(current = first, title = first.title, artist = first.artist, uri = first.uri, isPlaying = true, durationMs = first.durationMs)
    private val playlists = listOf(PlaylistView(Playlist(1, "Night drive"), FAKE_TRACKS.take(2).mapIndexed { i, t -> PlaylistItem(i + 1L, 1, t.uri, i) }))

    private var ui by mutableStateOf(AppUi())
    private var exited = false

    /** Drives the real OniContent with a tiny stand-in for the ViewModel: Back runs the same reducer. */
    private fun show(start: AppUi, hasPlayback: Boolean = true) {
        ui = start
        val actions = object : OniActions {
            override fun back() { ui = ui.afterBack(hasPlayback) }
            override fun selectPane(pane: Pane) { ui = ui.copy(stack = Nav.select(ui.stack, pane)) }
            override fun showDialog(dialog: Dialog?) { ui = ui.copy(dialog = dialog) }
            override fun exitApp() { exited = true }
        }
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    OniContent(ui, lib, playlists, player, null, hasRoot = true, a = actions, extras = OniExtras(frameMs = 0))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun systemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun reducerWalksDetailThenHomeThenExitPrompt() {
        var s = AppUi(stack = listOf(Screen.Browse, Screen.AlbumScreen("k"), Screen.NowPlaying))
        s = s.afterBack(true); assertEquals(listOf(Screen.Browse, Screen.AlbumScreen("k")), s.stack)
        s = s.afterBack(true); assertEquals(listOf(Screen.Browse), s.stack)
        s = s.afterBack(true); assertEquals(listOf(Screen.NowPlaying), s.stack)
        assertNull(s.dialog)
        s = s.afterBack(true); assertEquals(Dialog.ExitConfirm, s.dialog)
        s = s.afterBack(true); assertNull("Back on the prompt means Stay", s.dialog)
        assertEquals(listOf(Screen.NowPlaying), s.stack)
    }

    @Test fun systemBackReturnsToNowThenAsksBeforeExit() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1))))
        rule.onNodeWithContentDescription("Play").assertExists()
        systemBack() // detail pops to its parent
        assertEquals(listOf(Screen.Browse, Screen.Playlists), ui.stack.take(2))
        while (ui.stack.size > 1) systemBack()
        systemBack() // from the library pane: home is Now
        assertEquals(listOf(Screen.NowPlaying), ui.stack)
        rule.onAllNodesWithText("// EXIT?", ignoreCase = true).assertCountEquals(0)
        systemBack() // Now: the exit prompt
        rule.onNodeWithText("// EXIT?", ignoreCase = true).assertExists()
        systemBack() // Back on the prompt stays
        rule.onAllNodesWithText("// EXIT?", ignoreCase = true).assertCountEquals(0)
        systemBack()
        rule.onAllNodesWithText("Exit", substring = true, ignoreCase = true)[1].performClick()
        assertEquals(true, exited)
    }

    @Test fun deckBarIsOneInstanceThatSurvivesPaneChanges() {
        show(AppUi(stack = listOf(Screen.Browse)))
        rule.onAllNodesWithContentDescription("Deck bar").assertCountEquals(1)
        rule.onNodeWithContentDescription("02 Lists").performClick(); rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Deck bar").assertCountEquals(1)
        rule.onNodeWithContentDescription("03 Now").performClick(); rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Deck bar").assertCountEquals(0)
        rule.onNodeWithContentDescription("Previous pane, lists").assertExists()
        rule.onNodeWithContentDescription("04 Queue").performClick(); rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Deck bar").assertCountEquals(1)
    }

    @Test fun deckBarHandsOverToTheNowHintWithoutAGap() {
        show(AppUi(stack = listOf(Screen.Playlists)))
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("03 Now").performClick()
        // Sample the transition frame by frame: the bar slot is never empty, and for a while both are present.
        var both = 0
        repeat(14) {
            rule.mainClock.advanceTimeBy(40)
            val deck = rule.onAllNodesWithContentDescription("Deck bar").fetchSemanticsNodes().size
            val hint = rule.onAllNodesWithContentDescription("Previous pane, lists").fetchSemanticsNodes().size
            assertTrue("frame $it: deck=$deck hint=$hint leaves the bottom slot empty", deck + hint > 0 || it == 0)
            if (deck == 1 && hint == 1) both++
        }
        assertTrue("the deck bar slides out while the hint slides in (both present for $both samples)", both >= 2)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Deck bar").assertCountEquals(0)
    }

    @Test fun transitionFractionFollowsThePager() {
        assertEquals(0f, HudDeckTransition.visible(2f, 2), 0f)
        assertEquals(0.5f, HudDeckTransition.visible(1.5f, 2), 1e-6f)
        assertEquals(0.25f, HudDeckTransition.visible(2.25f, 2), 1e-6f)
        assertEquals(1f, HudDeckTransition.visible(0f, 2), 0f)
        assertEquals(1f, HudDeckTransition.visible(2f, null), 0f)
        assertEquals(40, HudDeckTransition.slotHeight(0f, 80, 40))
        assertEquals(80, HudDeckTransition.slotHeight(1f, 80, 40))
        assertEquals(60, HudDeckTransition.slotHeight(0.5f, 80, 40))
    }
}

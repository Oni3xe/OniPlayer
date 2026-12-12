package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.RoborazziActivity
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.Pane
import com.oni3xe.oniplayer.ui.PlayerUi
import com.oni3xe.oniplayer.ui.PlaylistView
import com.oni3xe.oniplayer.ui.Screen
import com.oni3xe.oniplayer.ui.Tab
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Layout standard v2 (ChromeKit 1.5.2) on the real OniPlayer screens: tab order, fixed dock slots, no Cancel. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class LayoutV2Test {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val lib = Library(FAKE_TRACKS)
    private val first = lib.songs.first()
    private val player = PlayerUi(current = first, title = first.title, artist = first.artist, uri = first.uri, isPlaying = true, durationMs = first.durationMs)
    private val playlists = listOf(PlaylistView(Playlist(1, "Night drive"), FAKE_TRACKS.take(2).mapIndexed { i, t -> PlaylistItem(i + 1L, 1, t.uri, i) }))

    private fun show(ui: AppUi) {
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    OniContent(ui, lib, playlists, player, null, hasRoot = true, a = object : OniActions {}, extras = com.oni3xe.oniplayer.ui.OniExtras(frameMs = 0))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun box(name: String) = rule.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()

    private fun assertLeftToRight(vararg names: String) {
        val boxes = names.map { box(it) }
        boxes.zipWithNext().forEachIndexed { i, (a, b) -> assertTrue("${names[i]} must be left of ${names[i + 1]}", a.right <= b.left) }
        val rows = boxes.map { it.top }
        rows.forEach { assertEquals("dock buttons share one row", rows.first().value, it.value, 0.5f) }
    }

    @Test fun browseTabsEndWithSettingsUnderTheCommandStrip() {
        show(AppUi(tab = Tab.Albums))
        assertLeftToRight(*Pane.entries.map { it.segment }.toTypedArray())
        assertTrue("strip sits above the library tabs", box("01 Library").bottom <= box(Tab.Artists.full).top)
        assertLeftToRight(*(Tab.entries.map { it.full } + "Settings").toTypedArray())
        assertLeftToRight("Play", "Search")
        rule.onNodeWithContentDescription("More").assertDoesNotExist()
        // 5 tabs in total (4 pages + Settings): the 48dp square 3-bar Settings tab.
        val s = box("Settings")
        assertEquals(48f, (s.right - s.left).value, 1f)
    }

    @Test fun tabsExposeRoleTabAndExactlyOneSelected() {
        show(AppUi(tab = Tab.Songs))
        val isTab = SemanticsMatcher("Role.Tab") { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
        val tabs = rule.onAllNodes(isTab)
        // Library sub-tabs (4 + Settings) plus the five strip segments.
        tabs.assertCountEquals(Tab.entries.size + 1 + Pane.entries.size)
        val selected = rule.onAllNodes(isTab and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        selected.assertCountEquals(2)
        rule.onNodeWithContentDescription(Tab.Songs.full).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription("01 Library").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription("Settings").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun settingsTabIsTheOnlySelectedTabOnSettings() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.Settings)))
        rule.onNodeWithContentDescription("Settings").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription(Tab.Artists.full).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun stripSegmentsAndDeckBarSelectPanes() {
        val picked = mutableListOf<Pane>()
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    OniContent(AppUi(), lib, playlists, player, null, hasRoot = true, a = object : OniActions { override fun selectPane(pane: Pane) { picked += pane } })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("04 Queue").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Deck bar").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Pane.Queue, Pane.Now), picked)
    }

    @Test fun deckBarOnPanesButNotOnNow() {
        show(AppUi(stack = listOf(Screen.Playlists)))
        rule.onNodeWithContentDescription("Deck bar").assertExists()
        assertTrue("deck bar is docked at the bottom", box("Deck bar").top > box("New playlist").bottom)
    }

    @Test fun listRowTapAndLongPressAreSeparate() {
        var taps = 0
        var longs = 0
        rule.setContent {
            CybrTheme {
                Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) {
                    com.oni3xe.oniplayer.ui.OniRow("Row title", "sub", showArt = true, onLongClick = { longs++ }, onClick = { taps++ })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Row title").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals("tap", 1 to 0, taps to longs)
        rule.onNodeWithText("Row title").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("long press must not also tap", 1 to 1, taps to longs)
        rule.onNodeWithText("Row title").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals("tap after a long press works again", 2 to 1, taps to longs)
    }

    @Test fun settingsIsTheLibraryPane() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.Settings)))
        rule.onNodeWithContentDescription("01 Library").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription("Deck bar").assertExists()
    }

    @Test fun detailDocksEndWithBack() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.AlbumScreen(lib.albums.first().key))))
        assertLeftToRight("Add album to playlist", "Play", "Back")
    }

    @Test fun nowPlayingHasUtilRowTransportAndBackDock() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)))
        assertLeftToRight("Add to playlist", "Queue", "Equalizer", "Edit tags")
        listOf("Shuffle", "Previous track", "Pause", "Next track", "Repeat").map { box(it) }.zipWithNext().forEach { (a, b) -> assertTrue(a.right <= b.left) }
        rule.onNodeWithContentDescription("03 Now").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription("Deck bar").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test fun playlistDetailActionsThenEditRevealsDelete() {
        show(AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1))))
        assertLeftToRight("Play", "Shuffle play")
        assertLeftToRight("Add tracks", "Edit playlist", "Export playlist")
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        // Toolbar: Play + Shuf and the three tools fill the same width, edge to edge.
        assertEquals(box("Play").left.value, box("Add tracks").left.value, 1f)
        assertEquals(box("Shuffle play").right.value, box("Export playlist").right.value, 1f)
        rule.onNodeWithContentDescription("Delete playlist").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit playlist").performClick()
        rule.waitForIdle()
        assertLeftToRight("Rename playlist", "Pin playlist", "Delete playlist")
    }

    @Test fun sourcesUseKitComponentsOnly() {
        val ui = File("src/main/java/com/oni3xe/oniplayer/ui").listFiles()!!.filter { it.extension == "kt" }
        assertTrue(ui.isNotEmpty())
        ui.forEach { f ->
            val src = f.readText()
            assertFalse("${f.name}: Cancel is retired (Back replaces it)", Regex("\"Cancel\"", RegexOption.IGNORE_CASE).containsMatchIn(src))
            assertFalse("${f.name}: in-window buttons are HudWindowButton", Regex("""\bHudButton\(""").containsMatchIn(src))
            assertFalse("${f.name}: old tabs/bars are replaced by HudNavTabs/HudDock", Regex("""\b(HudTab|HudTabRow|HudBottomBar|HudBottomActions)\(""").containsMatchIn(src))
            assertFalse("${f.name}: the More page is the kit More menu (HudMoreItem), not a window of ours", src.contains("Dialog.More"))
            assertFalse("${f.name}: no custom long-press wrapper (kit HudListRow has onLongClick)", ("awaitEachGesture" in src || "awaitFirstDown" in src))
            // Art.kt frames the album-art thumbnail itself, not a row.
            if (f.name != "Art.kt") assertFalse("${f.name}: list rows have no frame", src.contains(".border("))
            if (f.name == "Widgets.kt") {
                assertTrue("OniRow uses HudListRow(onLongClick, subtitleEllipsis = true)", "subtitleEllipsis = true" in src && "onLongClick = onLongClick" in src && "HudListRow(" in src)
            }
        }
    }
}

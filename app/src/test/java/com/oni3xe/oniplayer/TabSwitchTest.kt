package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.LocalPlaybackPosition
import com.oni3xe.oniplayer.ui.Nav
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.OniExtras
import com.oni3xe.oniplayer.ui.Pane
import com.oni3xe.oniplayer.ui.PlayerUi
import com.oni3xe.oniplayer.ui.Screen
import com.oni3xe.oniplayer.ui.VisualUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tab switching while a track plays: the live feed, the position tick and the simulated clock all run while the
 * user taps and swipes. Every tap must land (the last one wins, the strip shows it, its page is on screen), a swipe
 * must change the tab, and no frame may stall: the frame loop here draws every frame like a device does.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class TabSwitchTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val lib = Library(FAKE_TRACKS)
    private val first = lib.songs.first()
    private val ui = mutableStateOf(AppUi(stack = listOf(Nav.root(Pane.Library))))
    private val feed = mutableStateOf<FloatArray?>(Spectrum.simulated(0))
    private val position = mutableLongStateOf(0L)
    private val slowest = ArrayList<Long>()
    private var n = 0
    private val actions = object : OniActions {
        override fun selectPane(pane: Pane) { ui.value = ui.value.copy(stack = Nav.select(ui.value.stack, pane)) }
    }

    private fun start(live: Boolean) {
        val playing = PlayerUi(current = first, title = first.title, artist = first.artist, uri = first.uri, isPlaying = true, durationMs = first.durationMs)
        val visual = VisualUi(levelsNow = { feed.value }, live = live)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    CompositionLocalProvider(LocalPlaybackPosition provides position) {
                        OniContent(ui.value, lib, emptyList(), playing, null, hasRoot = true, a = actions, extras = OniExtras(stats = emptyMap(), visual = visual))
                    }
                }
            }
        }
        repeat(20) { frame() }
    }

    private val canvas by lazy { android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400, 860, android.graphics.Bitmap.Config.ARGB_8888)) }

    /** One frame with a feed frame every third frame and a position tick every thirty, then a real draw. */
    private fun frame() {
        n++
        if (n % 3 == 0) feed.value = Spectrum.simulated(n * 50L)
        if (n % 30 == 0) position.longValue = n * 16L
        val t = System.nanoTime()
        rule.mainClock.advanceTimeByFrame()
        rule.runOnUiThread { rule.activity.window.decorView.draw(canvas) }
        slowest += (System.nanoTime() - t) / 1_000_000
    }

    private fun tap(p: Pane) = rule.onNode(hasContentDescription(p.segment)).performClick()

    private fun assertOn(p: Pane) {
        assertEquals(Nav.root(p), ui.value.screen)
        rule.onNode(hasContentDescription(p.segment)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        val nowShown = rule.onAllNodes(hasContentDescription("Spectrum")).fetchSemanticsNodes().isNotEmpty()
        assertEquals("the Now page must be on screen exactly when NOW is the tab", p == Pane.Now, nowShown)
    }

    @Test fun rapidTapsDuringPlaybackLandOnTheLastTab() {
        start(live = true)
        val order = listOf(Pane.Now, Pane.Queue, Pane.Lists, Pane.Now, Pane.Library, Pane.Eq, Pane.Now, Pane.Queue, Pane.Library)
        for (p in order) { tap(p); repeat(2) { frame() } }
        repeat(60) { frame() }
        assertOn(Pane.Library)
        tap(Pane.Now); repeat(60) { frame() }
        assertOn(Pane.Now)
        tap(Pane.Queue); repeat(60) { frame() }
        assertOn(Pane.Queue)
        assertTrue("a frame stalled for ${slowest.max()} ms", slowest.max() < 1_500)
    }

    @Test fun everyTabIsReachableWhileTheSimulatedClockRuns() {
        start(live = false)
        for (p in listOf(Pane.Now, Pane.Library, Pane.Lists, Pane.Now, Pane.Eq, Pane.Queue, Pane.Now)) {
            tap(p); repeat(45) { frame() }
            assertOn(p)
        }
    }

    @Test fun swipingChangesTheTabDuringPlayback() {
        start(live = true)
        rule.onRoot().performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = 250) }
        repeat(60) { frame() }
        assertOn(Pane.Lists)
        rule.onRoot().performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = 250) }
        repeat(60) { frame() }
        assertEquals(Screen.NowPlaying, ui.value.screen)
    }
}

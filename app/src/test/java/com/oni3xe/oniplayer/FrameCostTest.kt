package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.TrackStats
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.playback.VisualFeed
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.ArtFx
import com.oni3xe.oniplayer.ui.HBarsGeometry
import com.oni3xe.oniplayer.ui.LocalPlaybackPosition
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.OniExtras
import com.oni3xe.oniplayer.ui.PlayerUi
import com.oni3xe.oniplayer.ui.Screen
import com.oni3xe.oniplayer.ui.SpectrumMode
import com.oni3xe.oniplayer.ui.VisualUi
import com.oni3xe.oniplayer.ui.VizFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A visualizer frame (~20 per second) and the position tick (2 per second) must not recompose Now Playing: they are read in
 * draw lambdas and small scopes only. A counting map stands in for a probe: the screen looks the favourite flag up
 * in [OniExtras.stats] once per pass of its content.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class FrameCostTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val lib = Library(FAKE_TRACKS)
    private val first = lib.songs.first()
    private var passes = 0
    private val stats = object : AbstractMap<String, TrackStats>() {
        override val entries: Set<Map.Entry<String, TrackStats>> = emptySet()
        override fun get(key: String): TrackStats? { passes++; return null }
    }

    @Test fun feedFramesAndPositionTicksDoNotRecomposeTheScreen() {
        val feed = mutableStateOf<FloatArray?>(Spectrum.simulated(0))
        var feedReads = 0
        val visual = VisualUi(levelsNow = { feedReads++; feed.value }, live = true)
        val position = mutableLongStateOf(0L)
        val playing = mutableStateOf(PlayerUi(current = first, title = first.title, artist = first.artist, uri = first.uri, isPlaying = true, durationMs = first.durationMs))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    CompositionLocalProvider(LocalPlaybackPosition provides position) {
                        OniContent(AppUi(stack = listOf(Screen.NowPlaying)), lib, emptyList(), playing.value, null, hasRoot = true, a = object : OniActions {}, extras = OniExtras(stats = stats, visual = visual, frameMs = null))
                    }
                }
            }
        }
        val decor = rule.activity.window.decorView
        val canvas = android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400, 860, android.graphics.Bitmap.Config.ARGB_8888))
        fun frame() { rule.mainClock.advanceTimeByFrame(); rule.runOnUiThread { decor.draw(canvas) } }
        repeat(8) { frame() }
        val settled = passes
        val reads = feedReads
        for (i in 1..60) {
            if (i % 3 == 0) feed.value = Spectrum.simulated(i * 50L)
            if (i % 30 == 0) position.longValue = i * 16L
            frame()
        }
        assertEquals("a feed frame or a position tick recomposed the screen", settled, passes)
        assertTrue("the visualizer must still read the feed when it draws", feedReads > reads)
        // The probe is live: a real state change (pause) does recompose the screen.
        playing.value = playing.value.copy(isPlaying = false)
        repeat(3) { frame() }
        assertTrue("probe never fired", passes > settled)
    }
}

class VizFrameTest {
    private var live: FloatArray? = null
    private var clock = 0L
    private val frame = VizFrame({ live }, { clock })

    @Test fun advancesOncePerDistinctInput() {
        val a = FloatArray(Spectrum.BANDS) { 0.5f }
        live = a
        val first = frame.levels(SpectrumMode.Live)
        assertSame(a, first)
        val peaks = frame.peaks(SpectrumMode.Live)
        // Drawing the same frame again must not step the peaks or the smoothing a second time.
        repeat(5) { assertSame(a, frame.levels(SpectrumMode.Live)) }
        assertSame(peaks, frame.peaks(SpectrumMode.Live))
        val b = FloatArray(Spectrum.BANDS) { 1f }
        live = b
        assertSame(b, frame.levels(SpectrumMode.Live))
        assertNotSame(peaks, frame.peaks(SpectrumMode.Live))
        assertTrue(frame.smoothed()[0] > 0.5f)
    }

    @Test fun simulatedFollowsTheClockAndStillIsPinned() {
        clock = 1_000
        assertArrayEquals(Spectrum.simulated(1_000), frame.levels(SpectrumMode.Simulated), 0f)
        clock = 2_000
        assertArrayEquals(Spectrum.simulated(2_000), frame.levels(SpectrumMode.Simulated), 0f)
        assertArrayEquals(Spectrum.simulated(0), frame.levels(SpectrumMode.Still), 0f)
    }

    @Test fun liveFallsBackToTheClockUntilTheFirstFrameAndFrozenHoldsTheLast() {
        clock = 700
        assertArrayEquals(Spectrum.simulated(700), frame.levels(SpectrumMode.Live), 0f)
        val a = FloatArray(Spectrum.BANDS) { 0.8f }
        live = a
        frame.levels(SpectrumMode.Live)
        val frozen = frame.levels(SpectrumMode.Frozen)
        assertArrayEquals(Spectrum.frozen(a), frozen, 1e-6f)
        // Frozen never advances the peaks.
        val before = frame.peaks(SpectrumMode.Frozen)
        live = FloatArray(Spectrum.BANDS) { 0.1f }
        frame.levels(SpectrumMode.Frozen)
        assertArrayEquals(before, frame.peaks(SpectrumMode.Frozen), 1e-6f)
    }
}

class HBarsGeometryTest {
    private val bars = HBarsGeometry.layout(artRight = 240f, windowWidth = 400f, artTop = 20f, artSize = 240f, cut = 36f, gapLeft = 12f, gapRight = 12f, pad = 6f)

    @Test fun tenLevelRectanglesBesideTheThumbnail() {
        assertEquals(10, bars.size)
        // A few px off the thumbnail's frame, a buffer short of the window's right frame, all the same length.
        assertTrue(bars.all { it.left == 252f && it.right == 388f })
        assertTrue(bars.all { it.left > 240f && it.right < 400f })
    }

    @Test fun spanFromTheTopRightCornerToTheRightSideClipCorner() {
        // The thumbnail's top is 20 and its chamfer starts at 20 + 240 - 36 = 224: the stack ends there, not at the full image height.
        assertTrue(bars.first().top >= 20f)
        assertTrue(bars.last().bottom <= 20f + 240f - 36f)
        assertTrue("fills the span to within a bar's padding", 224f - bars.last().bottom < 10f + 6f)
    }

    @Test fun barsAreEqualCrispAndSeparatedByPadding() {
        val h = bars.first().bottom - bars.first().top
        assertTrue(bars.all { it.bottom - it.top == h })
        assertTrue(bars.all { it.top == Math.floor(it.top.toDouble()).toFloat() && it.left == Math.floor(it.left.toDouble()).toFloat() })
        bars.zipWithNext().forEach { (a, b) -> assertEquals(6f, b.top - a.bottom, 0f) }
        assertEquals(252f, bars[0].fillRight(0f), 0f)
        assertEquals(388f, bars[0].fillRight(1f), 0f)
        assertEquals(252f + 68f, bars[0].fillRight(0.5f), 0f)
    }

    @Test fun noRoomMeansNoBars() {
        assertTrue(HBarsGeometry.layout(240f, 245f, 20f, 240f, 36f, 12f, 12f, 6f).isEmpty())
    }
}

class VisualFeedGroupTest {
    @Test fun groupKeepsTheLoudestLevelOfEachBand() {
        val levels = FloatArray(24) { if (it == 7) 1f else 0.1f }
        val g = VisualFeed.group(levels, 10)
        assertEquals(10, g.size)
        // Linear resampling would skip the spike at 7; grouping keeps it in the band that covers it.
        assertEquals(1f, g[3], 0f)
        assertTrue(g.filterIndexed { i, _ -> i != 3 }.all { it < 0.2f })
        assertEquals(0, VisualFeed.group(levels, 0).size)
        assertTrue(VisualFeed.group(FloatArray(0), 4).all { it == 0f })
    }
}

class GlitchScheduleTest {
    @Test fun scheduleMatchesTheWalkedGlitches() {
        var t = 0L
        for (i in 0 until 50) {
            val start = t + ArtFx.gapMs(i)
            val g = ArtFx.glitch(i, start)
            assertEquals(g, ArtFx.glitchAt(start))
            assertEquals(g, ArtFx.glitchAt(start + g.durationMs - 1))
            t = start + g.durationMs
        }
    }
}

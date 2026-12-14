package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.ui.HudDeckBarState
import com.oni3xe.oniplayer.ui.HudPaneScaffold
import com.oni3xe.oniplayer.ui.HudStripItem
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
 * What a pane swipe costs while all five panes stay composed: no pane may recompose while the pages slide, and no pane may be
 * measured again when the pager height does not change. A page that recomposed or measured every frame would be the
 * "15 fps while switching" on a phone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w400dp-h860dp-xhdpi")
class PaneTransitionCostTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val comps = IntArray(5)
    private val layouts = IntArray(5)
    private val draws = IntArray(5)
    private val selected = mutableIntStateOf(0)
    private val items = listOf("A", "B", "C", "D", "E").map { HudStripItem(it, null, it) }

    private fun start(deck: Boolean, hiddenPage: Int?) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CybrTheme {
                HudWindow(backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) }) {
                    HudPaneScaffold(
                        items = items, selected = selected.intValue, onSelect = { selected.intValue = it },
                        deckBar = if (deck) HudDeckBarState("Title", "Artist") else null,
                        deckHiddenOnPage = hiddenPage,
                        footer = { Box(Modifier.fillMaxSize()) },
                    ) { page ->
                        SideEffect { comps[page]++ }
                        Box(
                            Modifier.fillMaxSize()
                                .layout { m, c -> layouts[page]++; val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0) } }
                                .drawBehind { draws[page]++ },
                        ) { Text("page $page") }
                    }
                }
            }
        }
        // Every pane is composed (and measured) before the swipe: the pager fills its off-screen panes over a few frames.
        repeat(120) { rule.mainClock.advanceTimeByFrame() }
    }

    /** A slow drag across to the next page, a frame or two between moves, then let go and settle. */
    private fun drag(): Pair<List<Int>, List<Int>> {
        val c0 = comps.copyOf(); val l0 = layouts.copyOf()
        rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.9f, height * 0.5f)) }
        repeat(14) {
            rule.onRoot().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.05f, 0f)) }
            repeat(2) { rule.mainClock.advanceTimeByFrame() }
        }
        // Everything up to here is the transition itself: the pages slide while the finger moves.
        val dc = comps.indices.map { comps[it] - c0[it] }
        val dl = layouts.indices.map { layouts[it] - l0[it] }
        rule.onRoot().performTouchInput { up() }
        repeat(60) { rule.mainClock.advanceTimeByFrame() }
        return dc to dl
    }

    @Test fun draggingBetweenPanesDoesNotRecomposeOrRemeasureThem() {
        start(deck = true, hiddenPage = null)
        val (dc, dl) = drag()
        assertEquals("pane 1 must be the page now", 1, selected.intValue)
        println("PaneCost drag: recompositions per pane $dc, measures per pane $dl")
        assertTrue("panes recomposed while the pages slid: $dc", dc.all { it == 0 })
        assertTrue("panes measured while the pages slid: $dl", dl.all { it == 0 })
    }

    @Test fun draggingIntoTheDeckHiddenPageDoesNotRemeasureWhileTheBarSlides() {
        start(deck = true, hiddenPage = 1)
        val (dc, dl) = drag()
        println("PaneCost drag into deck-hidden page: recompositions per pane $dc, measures per pane $dl")
        assertTrue("panes recomposed while the pages slid: $dc", dc.all { it == 0 })
        assertTrue("panes measured while the deck bar slid: $dl", dl.all { it == 0 })
    }

    @Test fun draggingOutOfTheDeckHiddenPageDoesNotRemeasureEither() {
        selected.intValue = 1
        start(deck = true, hiddenPage = 1)
        val (dc, dl) = drag()
        println("PaneCost drag out of deck-hidden page: recompositions per pane $dc, measures per pane $dl")
        assertTrue("panes recomposed while the pages slid: $dc", dc.all { it == 0 })
        assertTrue("panes measured while the deck bar slid: $dl", dl.all { it == 0 })
    }
}

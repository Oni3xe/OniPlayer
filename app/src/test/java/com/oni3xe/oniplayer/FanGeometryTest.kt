package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.ui.FanGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fan maths of Now Playing: origin under the art; at the art's right edge the rendered bands (stroke outer edge,
 * glow clipped to it) span exactly the art height; the top band's rendered outer end lands on the tab-bar / right-frame corner.
 */
class FanGeometryTest {
    private fun check(widthDp: Float, headerDp: Float, density: Float) {
        val art = widthDp * 0.60f * density
        val g = FanGeometry.compute(0f, headerDp * density, art, widthDp * density, 0f, 24)
        assertTrue("origin x inside art: " + g.originX, g.originX >= g.artLeft - 0.01f && g.originX <= g.artRight + 0.01f)
        assertTrue("origin y inside art", g.originY >= g.artTop && g.originY <= g.artBottom)
        val (top, bottom) = g.leftExtent()
        assertEquals("top band top = art top", g.artTop, top, 1f)
        assertEquals("bottom band bottom = art bottom", g.artBottom, bottom, 1f)
        val (ex, ey) = g.topBandEnd()
        assertEquals("top band end x = right frame", g.cornerX, ex, 1f)
        assertEquals("top band end y = tab bar bottom", g.cornerY, ey, 1f)
    }

    @Test fun portrait411() = check(393f, 27.5f, 2f)  // header row + 8dp gap
    @Test fun portrait411HighDensity() = check(393f, 27.5f * 1.15f, 2.625f)  // font scale 1.15
    @Test fun portrait360() = check(342f, 27.5f, 2f)
    @Test fun landscape() = check(820f, 22f, 2.625f)
    @Test fun noGapMakesTheTopBandHorizontal() {
        val g = FanGeometry.compute(0f, 0f, 500f, 800f, 0f, 24)
        val (ex, ey) = g.topBandEnd()
        assertEquals(800f, ex, 1f)
        val (top, bottom) = g.leftExtent()
        assertEquals(g.artTop, top, 1f)
        assertEquals(g.artBottom, bottom, 1f)
        assertEquals(0f, ey, 1f)
    }

    @Test fun lowerSmallerArtFansWiderToTheSameCorner() {
        // Art lower (header + gap) and smaller: the top band still ends on the corner, and its rise is steeper.
        val before = FanGeometry.compute(0f, 39f, 512f, 786f, 0f, 24)
        val after = FanGeometry.compute(0f, 55f, 472f, 786f, 0f, 24)
        for (g in listOf(before, after)) {
            val (ex, ey) = g.topBandEnd()
            assertEquals(g.cornerX, ex, 1f)
            assertEquals(g.cornerY, ey, 1f)
            val (top, bottom) = g.leftExtent()
            assertEquals(g.artTop, top, 1f)
            assertEquals(g.artBottom, bottom, 1f)
        }
        fun slope(g: FanGeometry) = (g.artTop - g.cornerY) / (g.cornerX - g.artRight)
        assertTrue(slope(after) > slope(before))
    }

    @Test fun envelopeBoundsTheGlow() {
        val g = FanGeometry.compute(0f, 52f, 534f, 822f, 0f, 24)
        val e = g.envelope()
        assertEquals(g.cornerX, e[1].first, 0.01f)
        assertEquals(g.cornerY, e[1].second, 0.01f)
        // The envelope's top and bottom edges cross the art's right edge at the art's top and bottom.
        fun cross(a: Pair<Float, Float>, b: Pair<Float, Float>, x: Float) = a.second + (b.second - a.second) * (x - a.first) / (b.first - a.first)
        assertEquals(g.artTop, cross(e[0], e[1], g.artRight), 1f)
        assertEquals(g.artBottom, cross(e[3], e[2], g.artRight), 1f)
        // Every band's stroke outer edge stays inside the envelope at the art's right edge.
        for (b in g.bands) {
            val yc = b.sy + (g.artRight - b.sx) * (b.ey - b.sy) / (b.ex - b.sx)
            assertTrue(yc - b.stroke / 2 >= g.artTop - 1.5f)
            assertTrue(yc + b.stroke / 2 <= g.artBottom + 1.5f)
        }
    }
}

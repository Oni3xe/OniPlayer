package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.ui.ArtFx
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlitchPolishTest {
    @Test fun glitchIsBriefOccasionalAndSlicesAreThin() {
        for (i in 0 until 100) {
            assertTrue(ArtFx.durationMs(i) in 60..120)
            assertTrue(ArtFx.gapMs(i) in 3000..6000)
        }
        var t = 0L
        var seen = 0
        while (t < 60_000) {
            val g = ArtFx.glitchAt(t)
            if (g != null) {
                seen++
                val slices = ArtFx.slices(g)
                assertTrue(slices.size in 1..2)
                for (s in slices) {
                    assertTrue("thin: " + s.heightDp, s.heightDp in 2f..5f)
                    assertTrue(kotlin.math.abs(s.dxDp) in 2f..5f)
                    assertTrue(s.splitDp in 1f..2f)
                    assertTrue(s.top in 0f..1f)
                }
            }
            t += 10
        }
        assertTrue(seen > 0)
    }

    @Test fun scanlinesStayFaintAndOnePixel() {
        assertTrue(ArtFx.SCANLINE_ALPHA in 0.05f..0.08f)
        val src = File("src/main/java/com/oni3xe/oniplayer/ui/ArtFxOverlay.kt").readText()
        // One pixel high, every 3 dp, cached as a single path per size.
        assertTrue(src.contains("Rect(0f, y, size.width, y + 1f)"))
    }

    @Test fun noGrayBlocksAndReduceMotionGate() {
        val src = File("src/main/java/com/oni3xe/oniplayer/ui/ArtFxOverlay.kt").readText()
        assertFalse(src.contains("Color.Gray"))
        assertFalse(src.contains("Color.White"))
        assertFalse(src.contains("0xFF30" + "40"))
        // Slices redraw the art itself rather than painting blocks.
        assertTrue(src.contains("translate(left = dx)"))
        assertFalse(ArtFx.glitchAllowed(0f, reduceMotion = false, visible = true))
        assertFalse(ArtFx.glitchAllowed(1f, reduceMotion = false, visible = false))
    }
}

package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.playback.VisualFeed
import com.oni3xe.oniplayer.ui.ArtFx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualFeedTest {
    private val bands = FloatArray(24) { i -> (i % 5) / 4f }

    @Test fun barsAndOutlineFollowTheFftBands() {
        val bars = VisualFeed.bars(bands, 40)
        assertEquals(40, bars.size)
        assertEquals(bands.first(), bars.first(), 1e-5f)
        assertEquals(bands.last(), bars.last(), 1e-5f)
        assertTrue(bars.all { it in 0f..1f })
        val outline = VisualFeed.outline(bands, 48)
        assertEquals(48, outline.size)
        assertTrue(outline.all { it in 0f..1f })
        // Louder input gives a taller outline.
        val quiet = VisualFeed.outline(FloatArray(24) { 0.1f })
        val loud = VisualFeed.outline(FloatArray(24) { 0.9f })
        assertTrue(loud.average() > quiet.average())
    }

    @Test fun smoothingAttacksFasterThanItDecaysAndSettles() {
        val prev = FloatArray(4) { 0.5f }
        val up = VisualFeed.smooth(prev, FloatArray(4) { 1f })
        val down = VisualFeed.smooth(prev, FloatArray(4) { 0f })
        assertTrue(up[0] - 0.5f > 0.5f - down[0])
        var cur = FloatArray(4) { 0f }
        repeat(80) { cur = VisualFeed.smooth(cur, FloatArray(4) { 0.8f }) }
        assertEquals(0.8f, cur[0], 0.01f)
        // A single spike decays gradually instead of jumping back.
        val spike = VisualFeed.smooth(FloatArray(4) { 1f }, FloatArray(4) { 0f })
        assertTrue(spike[0] > 0.5f)
    }

    @Test fun outlineKeepsPeaksJaggedAndBarsDefaultToTwenty() {
        assertEquals(20, VisualFeed.bars(bands).size)
        // No neighbour smoothing: an isolated peak stays at full height.
        val spike = FloatArray(48) { i -> if (i == 20) 1f else 0f }
        val out = VisualFeed.outline(spike, 48)
        assertEquals(1f, out[20], 1e-5f)
        assertEquals(0f, out[19], 1e-5f)
        assertEquals(0f, out[21], 1e-5f)
    }

    @Test fun barsDecayQuicklyAndGlowEasesFaster() {
        val spike = VisualFeed.smooth(FloatArray(4) { 1f }, FloatArray(4) { 0f })
        assertTrue("decay should drop past halfway", spike[0] < 0.6f)
        // Glow: attack 0.7 covers most of the gap in one frame; release 0.3 still trails the attack.
        assertTrue(VisualFeed.ease(0f, 1f) >= 0.69f)
        assertTrue(VisualFeed.ease(0f, 1f) > 1f - VisualFeed.ease(1f, 0f))
    }

    @Test fun simFallbackWhenNotLiveOrNoLevels() {
        assertEquals(VisualFeed.Source.Simulated, VisualFeed.source(live = false, paused = false, reduceMotion = false))
        assertEquals(VisualFeed.Source.Live, VisualFeed.source(live = true, paused = false, reduceMotion = false))
        assertEquals(VisualFeed.Source.Frozen, VisualFeed.source(live = true, paused = true, reduceMotion = false))
        val sim = Spectrum.simulated(1_200)
        assertTrue(VisualFeed.frame(VisualFeed.Source.Live, null, 1_200, null).contentEquals(sim))
        assertTrue(VisualFeed.frame(VisualFeed.Source.Simulated, FloatArray(24) { 1f }, 1_200, null).contentEquals(sim))
        val live = FloatArray(24) { 0.3f }
        assertTrue(VisualFeed.frame(VisualFeed.Source.Live, live, 1_200, null).contentEquals(live))
    }

    @Test fun glowReachAndBrightnessRiseWithVolume() {
        val quiet = VisualFeed.glow(VisualFeed.volume(FloatArray(24) { 0.05f }))
        val mid = VisualFeed.glow(VisualFeed.volume(FloatArray(24) { 0.5f }))
        val loud = VisualFeed.glow(VisualFeed.volume(FloatArray(24) { 0.95f }))
        assertTrue(quiet.reach < mid.reach && mid.reach < loud.reach)
        assertTrue(quiet.brightness < mid.brightness && mid.brightness < loud.brightness)
        assertTrue(loud.reach <= 1f && loud.brightness <= 1f)
        assertEquals(0.5f, VisualFeed.volume(FloatArray(24) { 0.5f }), 1e-5f)
    }

    @Test fun glowEasingAttacksFasterThanReleaseAndSettles() {
        val up = VisualFeed.ease(0.2f, 0.8f) - 0.2f
        val down = 0.8f - VisualFeed.ease(0.8f, 0.2f)
        assertTrue(up > down)
        var v = 0f
        repeat(200) { v = VisualFeed.ease(v, 0.7f) }
        assertEquals(0.7f, v, 0.01f)
    }
}

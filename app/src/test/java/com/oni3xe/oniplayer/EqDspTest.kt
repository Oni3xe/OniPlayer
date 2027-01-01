package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.EqCurve
import com.oni3xe.oniplayer.playback.EqHeadroom
import com.oni3xe.oniplayer.playback.FloatEqDsp
import com.oni3xe.oniplayer.playback.ReplayGainInfo
import com.oni3xe.oniplayer.playback.ReplayGainParser
import com.oni3xe.oniplayer.playback.SoftLimiter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqDspTest {

    @Test
    fun flatOrDisabledEqIsBitTransparentBypass() {
        val disabled = EqHeadroom.compute(listOf(4f, 4f, 4f, 0f, 4f, 4f, 0f, 0f, 0f, 0f), eqEnabled = false)
        assertTrue(disabled.bypassed)
        assertFalse(disabled.eqActive)
        assertEquals(0f, disabled.eqPreampDb, 1e-5f)
        assertEquals(1f, disabled.preampLinear, 1e-6f)

        val flat = EqHeadroom.compute(EqCurve.flat(), eqEnabled = true)
        assertTrue(flat.bypassed)
        assertFalse(flat.eqActive)
        assertEquals(0f, flat.totalPreampDb, 1e-5f)
        assertEquals(1f, flat.preampLinear, 1e-6f)
    }

    @Test
    fun headroomCompensatesMaxPositiveBoost() {
        val bassAndMids = listOf(4f, 4f, 4f, 0f, 4f, 4f, 0f, 0f, 0f, 0f)
        val plan = EqHeadroom.compute(bassAndMids, eqEnabled = true)
        assertFalse(plan.bypassed)
        assertTrue(plan.eqActive)
        assertEquals(-4f, plan.eqPreampDb, 1e-5f)
        assertEquals(-4f, plan.totalPreampDb, 1e-5f)
        assertEquals(EqHeadroom.dbToLinear(-4f), plan.preampLinear, 1e-5f)

        val mixed = listOf(-3f, 6f, 2f, -6f, 0f, 4f, 0f, 0f, 0f, 0f)
        assertEquals(-6f, EqHeadroom.compute(mixed, eqEnabled = true).eqPreampDb, 1e-5f)

        // Pure cuts need zero headroom attenuation.
        val cutsOnly = listOf(-4f, -2f, 0f, 0f, -3f, 0f, 0f, 0f, 0f, 0f)
        val cutPlan = EqHeadroom.compute(cutsOnly, eqEnabled = true)
        assertFalse(cutPlan.bypassed)
        assertEquals(0f, cutPlan.eqPreampDb, 1e-5f)
    }

    @Test
    fun replayGainPeakProtectionPreventsClipping() {
        // Peak = 0.8 -> max safe boost is -20*log10(0.8) = +1.9382 dB. Requested +5 dB must clamp.
        val plan = EqHeadroom.compute(
            curveDb = EqCurve.flat(),
            eqEnabled = false,
            replayGainDb = 5f,
            replayGainPeak = 0.8f,
            replayGainEnabled = true,
        )
        assertFalse(plan.bypassed)
        assertTrue(plan.replayGainDb <= 1.94f)
        assertTrue(0.8f * EqHeadroom.dbToLinear(plan.replayGainDb) <= 1.0001f)

        // Unknown peak with positive ReplayGain must not blindly boost above 0 dB.
        val unknownPeak = EqHeadroom.compute(
            curveDb = EqCurve.flat(),
            eqEnabled = false,
            replayGainDb = 4f,
            replayGainPeak = null,
            replayGainEnabled = true,
        )
        assertTrue(unknownPeak.bypassed)
        assertEquals(0f, unknownPeak.replayGainDb, 1e-5f)

        // Negative ReplayGain combines with EQ headroom.
        val combined = EqHeadroom.compute(
            curveDb = listOf(4f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            eqEnabled = true,
            replayGainDb = -6.5f,
            replayGainPeak = 0.99f,
            replayGainEnabled = true,
        )
        assertEquals(-4f, combined.eqPreampDb, 1e-5f)
        assertEquals(-6.5f, combined.replayGainDb, 1e-5f)
        assertEquals(-10.5f, combined.totalPreampDb, 1e-5f)
    }

    @Test
    fun softLimiterIsExactIdentityBelowThresholdAndNeverClipsAbove() {
        val below = floatArrayOf(-0.95f, -0.5f, -0.1f, 0f, 0.25f, 0.96f)
        for (x in below) {
            assertEquals(x, SoftLimiter.process(x), 0f)
        }
        val above = floatArrayOf(1.0f, 1.2f, 2.0f, 5.0f, -1.0f, -3.5f)
        for (x in above) {
            val y = SoftLimiter.process(x)
            assertTrue("Sample $x clipped to $y", abs(y) < 1.0f)
            assertTrue("Sign mismatch for $x -> $y", (x > 0f) == (y > 0f))
        }
        assertEquals(0f, SoftLimiter.process(Float.NaN), 0f)
        assertEquals(0f, SoftLimiter.process(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun boostedBassAndMidsNeverClipFullScaleAudio() {
        val sampleRate = 48_000
        val frames = 4_800
        val channels = 2
        val buf = FloatArray(frames * channels)
        // Full-scale composite bass (62 Hz) + mid (1 kHz) signal at 0.99 peak.
        for (f in 0 until frames) {
            val t = f.toDouble() / sampleRate
            val s = (0.55 * sin(2.0 * PI * 62.0 * t) + 0.44 * sin(2.0 * PI * 1000.0 * t)).toFloat()
            buf[f * 2] = s
            buf[f * 2 + 1] = s
        }

        // Bypassed path must leave samples bit-identical.
        val copy = buf.copyOf()
        val dsp = FloatEqDsp(channels, sampleRate)
        dsp.update(EqCurve.flat(), EqHeadroom.compute(EqCurve.flat(), eqEnabled = true))
        dsp.processInterleaved(copy, copy.size)
        for (i in buf.indices) {
            assertEquals("Bypass altered sample $i", buf[i], copy[i], 0f)
        }

        // +4 dB bass and mids must never exceed 1.0f (0 dBFS).
        val boosted = listOf(4f, 4f, 4f, 2f, 4f, 4f, 2f, 0f, 0f, 0f)
        val plan = EqHeadroom.compute(boosted, eqEnabled = true)
        dsp.update(boosted, plan)
        dsp.processInterleaved(buf, buf.size)
        var maxPeak = 0f
        for (s in buf) {
            assertTrue("Non-finite output", s.isFinite())
            val a = abs(s)
            if (a > maxPeak) maxPeak = a
        }
        assertTrue("Expected audible signal, got $maxPeak", maxPeak > 0.3f)
        assertTrue("Boosted EQ clipped! peak=$maxPeak", maxPeak < 1.0f)
    }

    @Test
    fun replayGainParserHandlesTrackAlbumAndFormats() {
        val track = ReplayGainParser.fromPairs(
            listOf(
                "REPLAYGAIN_TRACK_GAIN" to "-6.42 dB",
                "REPLAYGAIN_TRACK_PEAK" to "0.988525",
                "REPLAYGAIN_ALBUM_GAIN" to "-5.10 dB",
                "REPLAYGAIN_ALBUM_PEAK" to "1.0",
            ),
        )
        assertEquals(ReplayGainInfo(-6.42f, 0.988525f), track)

        val albumFallback = ReplayGainParser.fromPairs(
            listOf(
                "replaygain_album_gain" to "+2.5 dB",
                "replaygain_album_peak" to "0.75",
            ),
        )
        assertEquals(ReplayGainInfo(2.5f, 0.75f), albumFallback)

        assertNull(ReplayGainParser.fromPairs(listOf("TITLE" to "Chippin' In")))
    }
}

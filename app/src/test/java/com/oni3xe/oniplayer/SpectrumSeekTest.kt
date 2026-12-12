package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.ui.SeekMath
import com.oni3xe.oniplayer.ui.Waveform
import com.oni3xe.oniplayer.ui.formatClock
import com.oni3xe.oniplayer.ui.genreSuggestions
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FFT to band mapping, smoothing, the styled fallback and the waveform seek math. */
class SpectrumSeekTest {
    /** A Visualizer-style FFT capture with one strong bin. */
    private fun fftWithBin(n: Int, bin: Int, re: Int = 120): ByteArray = ByteArray(n).also { it[2 * bin] = re.toByte() }

    @Test fun edgesAreLogSpacedAndBounded() {
        val e = Spectrum.edges()
        assertEquals(Spectrum.BANDS + 1, e.size)
        assertEquals(40.0, e.first(), 1e-6)
        assertEquals(16_000.0, e.last(), 1e-3)
        val r = e[1] / e[0]
        for (i in 1 until e.size) assertEquals(r, e[i] / e[i - 1], 1e-6)
    }

    @Test fun magnitudesFollowTheVisualizerLayout() {
        val fft = byteArrayOf(10, -20, 3, 4, 0, 0, 6, 8)
        assertArrayEquals(floatArrayOf(10f, 5f, 0f, 10f, 20f), Spectrum.magnitudes(fft), 1e-4f)
    }

    @Test fun aToneLightsTheRightBand() {
        val n = 1024
        val rate = 44_100
        val binHz = rate.toDouble() / n
        val bin = (1_000 / binHz).toInt() // ~1 kHz
        val bands = Spectrum.bands(fftWithBin(n, bin), rate)
        assertEquals(Spectrum.BANDS, bands.size)
        val hz = bin * binHz
        val e = Spectrum.edges()
        val expected = (0 until Spectrum.BANDS).first { hz >= e[it] && hz < e[it + 1] }
        assertEquals(expected, bands.indices.maxByOrNull { bands[it] })
        assertTrue(bands[expected] > 0.5f)
        assertEquals(0f, bands[0], 0f)
        assertEquals(0f, bands.last(), 0f)
    }

    @Test fun silenceAndBadInputAreZero() {
        assertTrue(Spectrum.bands(ByteArray(1024), 44_100).all { it == 0f })
        assertTrue(Spectrum.bands(ByteArray(0), 44_100).all { it == 0f })
        assertTrue(Spectrum.bands(ByteArray(1024), 0).all { it == 0f })
        assertEquals(0f, Spectrum.level(0f), 0f)
        assertEquals(1f, Spectrum.level(1_000f), 0f)
    }

    @Test fun smoothingAttacksFastAndDecaysSlowly() {
        val up = Spectrum.smooth(floatArrayOf(0f), floatArrayOf(1f))[0]
        val down = Spectrum.smooth(floatArrayOf(1f), floatArrayOf(0f))[0]
        assertTrue(up > 0.5f)
        assertTrue(down > 0.5f)
        assertArrayEquals(floatArrayOf(0.4f), Spectrum.smooth(null, floatArrayOf(0.4f)), 1e-6f)
        val pk = Spectrum.peaks(floatArrayOf(0.9f), floatArrayOf(0.2f))[0]
        assertTrue(pk < 0.9f && pk >= 0.2f)
    }

    @Test fun simulatedIsDeterministicAndInRange() {
        val a = Spectrum.simulated(1_234)
        assertArrayEquals(a, Spectrum.simulated(1_234), 0f)
        assertEquals(Spectrum.BANDS, a.size)
        assertTrue(a.all { it in 0f..1f })
        assertEquals(Spectrum.BANDS, Spectrum.frozen(null).size)
    }

    @Test fun seekMath() {
        assertEquals(0.5f, SeekMath.fraction(110f, 220f, 10f, 10f), 1e-6f)
        assertEquals(0f, SeekMath.fraction(-50f, 200f), 0f)
        assertEquals(1f, SeekMath.fraction(500f, 200f), 0f)
        assertEquals(105_500L, SeekMath.positionMs(0.5f, 211_000))
        assertEquals(0L, SeekMath.positionMs(0.5f, 0))
        assertEquals(0.25f, SeekMath.fractionOf(50_000, 200_000), 1e-6f)
        assertEquals(1f, SeekMath.fractionOf(300_000, 200_000), 0f)
        assertEquals(128_000L, SeekMath.remainingMs(83_000, 211_000))
        assertEquals(39, SeekMath.percent(83_000, 211_000))
        assertEquals(30, SeekMath.playedColumns(0.5f, 60))
        assertEquals(60, SeekMath.playedColumns(2f, 60))
        assertEquals(88_000L, SeekMath.step(83_000, 211_000, forward = true))
        assertEquals(0L, SeekMath.step(2_000, 211_000, forward = false))
        assertEquals(211_000L, SeekMath.step(209_000, 211_000, forward = true))
        assertEquals("01:23", formatClock(83_000))
        assertEquals("1:01:01", formatClock(3_661_000))
    }

    @Test fun waveformIsSeededAndNormalised() {
        val w = Waveform.columns("content://t/a.flac", 64)
        assertEquals(64, w.size)
        assertArrayEquals(w, Waveform.columns("content://t/a.flac", 64), 0f)
        assertTrue(w.all { it in 0f..1f })
        assertTrue(!w.contentEquals(Waveform.columns("content://t/b.flac", 64)))
    }

    @Test fun genreSuggestionsPreferPrefixMatches() {
        assertEquals(listOf("Synthwave", "Darksynth", "Cyberpunk"), genreSuggestions("Sy"))
        assertTrue("Darksynth" !in genreSuggestions("darksynth"))
        assertEquals(3, genreSuggestions("").size)
    }
}

package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.EqBackend
import com.oni3xe.oniplayer.data.EqBackendChoice
import com.oni3xe.oniplayer.data.EqCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqCurveTest {
    @Test fun interpolationPassesThroughThePoints() {
        val c = listOf(3f, -2f, 5f, 0f, 1f, -4f, 2f, 6f, -1f, 0f)
        EqCurve.FREQS.forEachIndexed { i, f -> assertEquals(c[i], EqCurve.valueAt(c, f.toFloat()), 1e-3f) }
    }

    @Test fun interpolationNeverOvershootsItsNeighbours() {
        val c = listOf(0f, 0f, 12f, 12f, -12f, -12f, 0f, 6f, 6f, -6f)
        var hz = 31f
        while (hz <= 16000f) {
            val v = EqCurve.valueAt(c, hz)
            // find the segment
            var k = 0
            while (k < 8 && hz > EqCurve.FREQS[k + 1]) k++
            val lo = minOf(c[k], c[k + 1]) - 1e-3f
            val hi = maxOf(c[k], c[k + 1]) + 1e-3f
            assertTrue("hz " + hz + " value " + v, v in lo..hi)
            hz *= 1.03f
        }
    }

    @Test fun outsideTheRangeTheEndsAreHeld() {
        val c = listOf(4f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -3f)
        assertEquals(4f, EqCurve.valueAt(c, 10f), 1e-4f)
        assertEquals(-3f, EqCurve.valueAt(c, 20000f), 1e-4f)
    }

    @Test fun flatCurveStaysFlatEverywhere() {
        var hz = 20f
        while (hz < 22000f) { assertEquals(0f, EqCurve.valueAt(EqCurve.flat(), hz), 1e-5f); hz *= 1.2f }
    }

    @Test fun mapsTenBandsOntoLegacyBands() {
        val c = listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)
        val five = listOf(60, 230, 910, 3600, 14000)
        val mapped = EqCurve.mapToLegacy(c, five)
        assertEquals(5, mapped.size)
        assertEquals(c[0], EqCurve.mapToLegacy(c, listOf(31)).single(), 1e-4f)
        assertEquals(c[9], EqCurve.mapToLegacy(c, listOf(16000)).single(), 1e-4f)
        assertTrue(mapped[0] > mapped[2]) // bass boost fades toward the mids
        assertTrue(mapped.all { it >= EqCurve.MIN_DB && it <= EqCurve.MAX_DB })
        // a legacy band sitting on a curve band gets that band's gain
        assertEquals(2f, EqCurve.mapToLegacy(c, listOf(250)).single(), 1e-3f)
        // more legacy bands than curve bands still works
        assertEquals(15, EqCurve.mapToLegacy(c, (0 until 15).map { 30 + it * 1200 }).size)
    }

    @Test fun nameRules() {
        val taken = listOf("Mine", "Yours")
        assertNotNull(EqCurve.nameError("   ", taken))
        assertNotNull(EqCurve.nameError("mine", taken))
        assertNotNull(EqCurve.nameError("x".repeat(EqCurve.NAME_MAX + 1), taken))
        assertNull(EqCurve.nameError("x".repeat(EqCurve.NAME_MAX), taken))
        assertNull(EqCurve.nameError("New", taken))
        assertNull(EqCurve.nameError("mine", taken, self = "Mine")) // renaming to its own name
    }

    @Test fun presetsAreTenBandsWithinRange() {
        assertEquals(9, EqCurve.PRESETS.size)
        EqCurve.PRESETS.forEach { (_, g) -> assertEquals(10, g.size); assertTrue(g.all { it in EqCurve.MIN_DB..EqCurve.MAX_DB }) }
    }

    @Test fun backendFallbackOrder() {
        assertEquals(EqBackend.Dynamics, EqBackendChoice.choose(34, dynamicsOk = true, legacyOk = true))
        assertEquals(EqBackend.Legacy, EqBackendChoice.choose(34, dynamicsOk = false, legacyOk = true))
        assertEquals(EqBackend.Legacy, EqBackendChoice.choose(26, dynamicsOk = true, legacyOk = true)) // DynamicsProcessing is API 28+
        assertEquals(EqBackend.Unavailable, EqBackendChoice.choose(34, dynamicsOk = false, legacyOk = false))
        assertEquals(EqBackend.Unavailable, EqBackendChoice.choose(27, dynamicsOk = false, legacyOk = false))
    }
}

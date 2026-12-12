package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.data.EqSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class EqSettingsTest {
    @Test
    fun roundTripAndDefaults() {
        val s = EqSettings(enabled = true, preset = EqSettings.CUSTOM, custom = listOf(-300, 0, 150, 600, -1500))
        assertEquals(s, EqSettings.decode(EqSettings.encode(s)))
        assertEquals(EqSettings(false, 3, emptyList()), EqSettings.decode(EqSettings.encode(EqSettings(false, 3))))
        assertEquals(EqSettings(), EqSettings.decode(null))
        assertEquals(EqSettings(), EqSettings.decode("junk"))
    }
}

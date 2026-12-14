package com.oni3xe.oniplayer

import androidx.compose.ui.unit.dp
import com.oni3xe.oniplayer.ui.Landscape
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeRuleTest {
    @Test fun phonesOnTheirSideAreLandscape() {
        assertTrue(Landscape.of(640.dp, 360.dp))
        assertTrue(Landscape.of(915.dp, 412.dp))
    }

    @Test fun portraitAndSquarishWindowsKeepThePortraitLayout() {
        assertFalse(Landscape.of(360.dp, 640.dp))
        assertFalse(Landscape.of(600.dp, 600.dp))
        assertFalse(Landscape.of(700.dp, 600.dp))
    }
}

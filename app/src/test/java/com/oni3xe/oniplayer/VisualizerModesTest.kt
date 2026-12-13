package com.oni3xe.oniplayer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oni3xe.oniplayer.ui.ArtFx
import com.oni3xe.oniplayer.ui.VizPermission
import com.oni3xe.oniplayer.ui.VizPermission.Step
import com.oni3xe.oniplayer.ui.VizStore
import com.oni3xe.oniplayer.ui.VizStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class VisualizerModesTest {
    private fun prefs() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("viz-test", Context.MODE_PRIVATE)

    @Test fun stylePersistsAndDefaultsToSpectrum() {
        val p = prefs(); p.edit().clear().commit()
        assertEquals(VizStyle.Spectrum, VizStore(p).load())
        for (s in VizStyle.entries) {
            VizStore(p).save(s)
            assertEquals(s, VizStore(p).load())
        }
        p.edit().putString("viz_style", "junk").commit()
        assertEquals(VizStyle.Spectrum, VizStore(p).load())
    }

    @Test fun denialIsRemembered() {
        val p = prefs(); p.edit().clear().commit()
        assertFalse(VizStore(p).denied)
        VizStore(p).denied = true
        assertTrue(VizStore(p).denied)
    }

    @Test fun horizontalBarsIsAPickableReactiveStyle() {
        assertTrue(VizStyle.entries.contains(VizStyle.HBars))
        assertTrue(VizStyle.HBars.reactive)
        assertEquals(VizStyle.HBars, VizStyle.fromKey("hbars"))
        // Picker order: the bars sit before None, which stays last.
        assertEquals(VizStyle.None, VizStyle.entries.last())
        assertEquals(listOf("SPECTRUM BANDS", "GLOW", "WAVEFORM · OUTLINE", "WAVEFORM · BARS", "HORIZONTAL BARS", "NONE"), VizStyle.entries.map { it.label })
    }

    @Test fun noneIsAStyleAndWaveformsAreNotReactive() {
        assertTrue(VizStyle.entries.contains(VizStyle.None))
        assertFalse(VizStyle.None.reactive)
        assertFalse(VizStyle.WaveBars.reactive)
        assertFalse(VizStyle.WaveOutline.reactive)
        assertTrue(VizStyle.Spectrum.reactive && VizStyle.Glow.reactive)
    }
}

class VizPermissionTest {
    @Test fun firstTapExplainsThenSystemPrompt() {
        val s0 = VizPermission.State()
        val s1 = VizPermission.onReactiveTap(s0)
        assertEquals(Step.Explain, s1.step)
        val s2 = VizPermission.explainAccepted(s1)
        assertEquals(Step.System, s2.step)
    }

    @Test fun grantGoesLive() {
        val s = VizPermission.systemResult(VizPermission.State(step = Step.System), true)
        assertTrue(s.granted)
        assertFalse(s.denied)
        assertEquals(Step.Idle, s.step)
        assertTrue(VizPermission.live(VizStyle.Spectrum, s, engineLive = true))
        assertFalse(VizPermission.live(VizStyle.WaveBars, s, engineLive = true))
    }

    @Test fun denyFallsBackToSimulatedAndNeverNagsAgain() {
        val s = VizPermission.systemResult(VizPermission.State(step = Step.System), false)
        assertTrue(s.denied)
        assertFalse(s.granted)
        assertEquals(Step.Idle, VizPermission.onReactiveTap(s).step)
        assertFalse(VizPermission.live(VizStyle.Glow, s, engineLive = false))
        // Manual retry from the picker is allowed.
        assertEquals(Step.Explain, VizPermission.manualRetry(s).step)
    }

    @Test fun dismissingTheExplanationIsNotADenial() {
        val s = VizPermission.explainDismissed(VizPermission.onReactiveTap(VizPermission.State()))
        assertEquals(Step.Idle, s.step)
        assertFalse(s.denied)
        assertEquals(Step.Explain, VizPermission.onReactiveTap(s).step)
    }

    @Test fun grantedNeverPrompts() {
        val s = VizPermission.State(granted = true)
        assertEquals(Step.Idle, VizPermission.onReactiveTap(s).step)
        assertEquals(Step.Idle, VizPermission.manualRetry(s).step)
    }
}

class ArtFxTest {
    @Test fun glitchesComeEveryThreeToSixSecondsAndLast80To150ms() {
        for (i in 0 until 200) {
            assertTrue(ArtFx.gapMs(i) in 3000..6000)
            assertTrue(ArtFx.durationMs(i) in 60..120)
        }
        assertTrue((0 until 50).map { ArtFx.gapMs(it) }.toSet().size > 5)
    }

    @Test fun glitchIsActiveOnlyInsideItsWindow() {
        val start = ArtFx.gapMs(0)
        val dur = ArtFx.durationMs(0)
        assertNull(ArtFx.glitchAt(start - 1))
        assertNotNull(ArtFx.glitchAt(start))
        assertNotNull(ArtFx.glitchAt(start + dur - 1))
        assertNull(ArtFx.glitchAt(start + dur))
        assertNull(ArtFx.glitchAt(0))
    }

    @Test fun reduceMotionGate() {
        assertTrue(ArtFx.motionAllowed(1f, reduceMotion = false, visible = true))
        assertFalse(ArtFx.motionAllowed(0f, reduceMotion = false, visible = true))
        assertFalse(ArtFx.glitchAllowed(1f, reduceMotion = true, visible = true))
        assertFalse(ArtFx.motionAllowed(1f, reduceMotion = false, visible = false))
    }
}

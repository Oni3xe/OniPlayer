package com.oni3xe.oniplayer

import com.oni3xe.oniplayer.chromekit.Tokens
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromekitPinTest {
    @Test
    fun tokensAreChromekit1_2_0() {
        assertEquals("1.2.0", Tokens.VERSION)
        assertEquals(0f, Tokens.Shape.CORNER_RADIUS_DP)
    }

    @Test
    fun submoduleIsPinnedToChromekitV1_5_2() {
        val proc = ProcessBuilder("git", "-C", File("..", "chromekit").absolutePath, "rev-parse", "HEAD").redirectErrorStream(true).start()
        val sha = proc.inputStream.bufferedReader().readText().trim()
        assertEquals(0, proc.waitFor())
        assertTrue("chromekit must be pinned to v1.5.2 (e516e5e), got $sha", sha.startsWith("e516e5e"))
        assertEquals("1.2.0", File("..", "chromekit.version").readText().trim())
        assertTrue(File("..", ".gitmodules").readText().contains("https://github.com/Oni3xe/ChromeKit.git"))
    }

    @Test
    fun manifestIsOfflineAndSafOnly() {
        val m = File("src/main/AndroidManifest.xml").readText()
        val requested = Regex("""<uses-permission android:name="([^"]+)" />""").findAll(m).map { it.groupValues[1] }.toSet()
        assertFalse(requested.contains("android.permission.INTERNET"))
        assertFalse(requested.any { it.contains("STORAGE") || it.contains("READ_MEDIA") })
        assertTrue(m.contains("""android:name="android.permission.INTERNET" tools:node="remove""""))
    }
}

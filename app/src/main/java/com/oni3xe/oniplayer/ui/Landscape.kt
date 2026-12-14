package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * True when the window is clearly wider than tall (a phone turned sideways). Screens read it to swap the layout:
 * the pane strip becomes a rail on the left, the deck bar and headers shrink, Now Playing goes two-pane, and the
 * bottom dock moves beside the mini player. It follows the window size, not the device orientation, so split
 * screen and tests behave the same way.
 */
val LocalLandscape = staticCompositionLocalOf { false }

object Landscape {
    /** Wider than tall by at least a fifth: a square-ish window (a foldable) keeps the portrait layout. */
    fun of(width: Dp, height: Dp): Boolean = width > height * 1.2f

    /** Width of the bottom dock when it sits beside the mini player. Two or three buttons fit at this size. */
    val DockWidth = 280.dp
}

/** Measures the window and provides [LocalLandscape] to [content]. */
@Composable
fun ProvideLandscape(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        CompositionLocalProvider(LocalLandscape provides Landscape.of(maxWidth, maxHeight)) { content() }
    }
}

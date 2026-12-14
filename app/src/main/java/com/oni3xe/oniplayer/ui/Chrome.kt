package com.oni3xe.oniplayer.ui

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import com.oni3xe.chromekit.HudDock
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudDockEnd
import com.oni3xe.chromekit.HudForm
import com.oni3xe.chromekit.HudFormRow
import com.oni3xe.chromekit.HudNavTabs
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudRowTab
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.rememberHudBackGuard
import com.oni3xe.chromekit.theme.ChromekitSettingsContent
import com.oni3xe.chromekit.theme.BackgroundMode
import com.oni3xe.chromekit.theme.ChromekitSection
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.chromekit.theme.LauncherThemeContract
import com.oni3xe.chromekit.theme.chromekitGlassBackground
import com.oni3xe.oniplayer.BuildConfig
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.chromekit.Tokens as AppTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val WALLPAPER_MAX_BYTES = 8 * 1024 * 1024

/**
 * Glass backdrop, same wiring as Notes / OpSync: follow the launcher, resolve DEFAULT with a
 * shared wallpaper URI through [LauncherThemeContract.effectiveBackground], and open the image
 * with [ChromekitThemeState.openSharedWallpaper]. Glass blur uses [chromekitGlassBackground].
 */
@Composable
fun ThemeBackdrop(state: ChromekitThemeState) {
    val tokens = CybrTheme.tokens
    val following = state.followingLauncher
    val mode = LauncherThemeContract.effectiveBackground(state.background, state.wallpaperUri)
    val wallpaper = produceState<ImageBitmap?>(null, following, mode, state.wallpaperUri) {
        value = null
        if (following && mode == BackgroundMode.IMPORT) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    state.openSharedWallpaper()?.use { stream ->
                        val bytes = readCapped(stream, WALLPAPER_MAX_BYTES) ?: return@use null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
    }
    val fill = if (mode == BackgroundMode.NONE) Color(AppTokens.Color.BG) else tokens.colors.bg
    val layer = Modifier.fillMaxSize().chromekitGlassBackground(tokens)
    val image = wallpaper.value
    if (image != null) {
        Image(image, contentDescription = null, modifier = layer, contentScale = ContentScale.Crop)
    } else {
        Box(layer.background(fill))
    }
}

/** Light icons, transparent bars, no contrast scrim — never an opaque status or nav fill. */
@Composable
fun OniBars() {
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
    }
}

/**
 * Settings tab (layout v2): the kit's [ChromekitSettingsContent] (THEME first: launcher sync, picker,
 * glass, shadow), then the app's LIBRARY section. Folder helpers are in-window buttons; the dock is
 * the main dock, like every other tab.
 */
@Composable
fun SettingsScreen(ui: AppUi, lib: Library, a: OniActions, themeState: ChromekitThemeState?) {
    val t = CybrTheme.tokens
    Page("Settings", tabs = { MainTabs(ui, a) }, dock = {}) {
        val library: @Composable ColumnScope.() -> Unit = {
            ChromekitSection("Library") {
                HudForm {
                    HudFormRow("Folder") { Text(ui.rootLabel ?: "NOT SET", style = t.type.data, color = t.colors.cyan) }
                    ui.scanStatus?.let { status -> HudFormRow("Scan") { Text(status, style = t.type.data, color = t.colors.textMuted) } }
                }
                HudWindowButtonRow(
                    listOf(
                        HudRowButton("Pick folder", onClick = a::pickFolder),
                        HudRowButton("Rescan", enabled = ui.rootLabel != null && !ui.scanning, onClick = a::rescan),
                    ),
                )
            }
        }
        val m = Modifier.fillMaxWidth().weight(1f)
        if (themeState != null) ChromekitSettingsContent(themeState, library, m) else ChromekitSettingsContent(appOptions = library, modifier = m)
    }
}

/** The mini player for browse-type pages; [OniContent] provides it, [Page] places it above the dock. */
val LocalMiniPlayer = compositionLocalOf<@Composable () -> Unit> { {} }

/**
 * The layout-v2 skeleton every screen uses, top to bottom: header, tabs (main pages only), the page
 * body (fills the rest and scrolls), the mini player when [mini], then the dock.
 */
@Composable
fun Page(
    title: String,
    dock: @Composable () -> Unit,
    tabs: (@Composable () -> Unit)? = null,
    mini: Boolean = false,
    status: @Composable RowScope.() -> Unit = {},
    /** False when the pane draws its own status line (Now Playing puts it over the art). */
    showStatus: Boolean = true,
    body: @Composable ColumnScope.() -> Unit,
) {
    if (LocalPane.current) {
        // Inside the Command Strip: the strip names the pane, the deck bar replaces mini player and dock.
        Column(Modifier.fillMaxSize()) {
            val t = CybrTheme.tokens
            if (showStatus) Row(
                Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(t.spacing.m, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("// " + title.uppercase(), style = t.type.data.copy(fontSize = 9.5.sp), color = t.colors.cyanDim, maxLines = 1)
                status()
            }
            tabs?.invoke()
            Column(Modifier.fillMaxWidth().weight(1f)) { body() }
        }
        return
    }
    if (LocalLandscape.current) {
        // Sideways: a thin header, and the mini player and the dock share the bottom row instead of stacking.
        Column(Modifier.fillMaxSize()) {
            LandscapeHeader(title, status)
            tabs?.invoke()
            Column(Modifier.fillMaxWidth().weight(1f)) { body() }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) { if (mini) LocalMiniPlayer.current() }
                Box(Modifier.width(Landscape.DockWidth)) { dock() }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Header(title, status)
        tabs?.invoke()
        Column(Modifier.fillMaxWidth().weight(1f)) { body() }
        if (mini) LocalMiniPlayer.current()
        dock()
    }
}

/** The landscape header: one thin row, the title on the left and the status on the right, over a hairline. */
@Composable
private fun LandscapeHeader(title: String, status: @Composable RowScope.() -> Unit) {
    val t = CybrTheme.tokens
    Row(
        Modifier.fillMaxWidth().height(30.dp).padding(horizontal = t.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.spacing.m),
    ) {
        Text("// ${title.uppercase()}", style = t.type.header.copy(fontSize = 15.sp), color = t.colors.red, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        status()
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp).height(1.dp).drawBehind { drawRect(t.colors.redDeep) })
}

/** Browse tabs ([Tab.entries], short labels) with Settings as the far-right tab (5 tabs: the 3-bar icon). */
@Composable
fun MainTabs(ui: AppUi, a: OniActions) {
    val settings = ui.screen == Screen.Settings
    HudNavTabs(
        tabs = Tab.entries.map { tab -> HudRowTab(tab.short, tab.full, selected = !settings && ui.tab == tab) { a.setTab(tab) } },
        settingsSelected = settings,
        onSettings = { a.open(Screen.Settings) },
        modifier = Modifier.padding(horizontal = Tokens.Layout.ACTION_GUTTER_DP.dp),
    )
}

/**
 * Detail dock: `[ BACK ]`, `[ PRIMARY ] [ BACK ]` or `[ SECONDARY ] [ PRIMARY ] [ BACK ]`. These pages hold no
 * unsaved edits, so Back leaves at once (the system back goes through the root handler, same rule).
 */
@Composable
fun BackDock(a: OniActions, primary: HudDockAction? = null, secondary: HudDockAction? = null) {
    val guard = rememberHudBackGuard(dirty = false, onBack = a::back, systemBack = false)
    HudDock(HudDockEnd.Back(guard), primary = primary, secondary = secondary)
}

@Composable
fun rememberOniTheme(): ChromekitThemeState =
    com.oni3xe.chromekit.theme.rememberChromekitThemeState(allowDebug = BuildConfig.DEBUG || BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)

internal fun readCapped(stream: java.io.InputStream, max: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val n = stream.read(buf)
        if (n < 0) break
        total += n
        if (total > max) return null
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

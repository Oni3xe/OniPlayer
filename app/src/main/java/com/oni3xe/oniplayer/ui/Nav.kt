package com.oni3xe.oniplayer.ui

import com.oni3xe.oniplayer.BuildConfig
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.playback.EqUi

/** The five panes of the Command Strip (nav concept B), in strip and swipe order. */
enum class Pane(val number: String, val label: String) {
    Library("01", "Library"),
    Lists("02", "Lists"),
    Now("03", "Now"),
    Queue("04", "Queue"),
    Eq("05", "EQ");

    /** Accessibility name of the strip segment ("02 Lists"). */
    val segment: String get() = number + " " + label
}

/**
 * Pure route rules for the strip. The back stack is a list of [Screen]s; a "surface" is a screen that
 * is a pane (Settings is the Library pane's last sub-tab). Panes are flat: switching pane replaces the
 * stack, except from a detail page, where the pane is pushed so Back returns to that page.
 */
object Nav {
    fun paneOf(screen: Screen): Pane? = when (screen) {
        Screen.Browse, Screen.Settings -> Pane.Library
        Screen.Playlists -> Pane.Lists
        Screen.NowPlaying -> Pane.Now
        Screen.Queue -> Pane.Queue
        Screen.Eq -> Pane.Eq
        else -> null
    }

    fun root(pane: Pane): Screen = when (pane) {
        Pane.Library -> Screen.Browse
        Pane.Lists -> Screen.Playlists
        Pane.Now -> Screen.NowPlaying
        Pane.Queue -> Screen.Queue
        Pane.Eq -> Screen.Eq
    }

    fun isSurface(screen: Screen): Boolean = paneOf(screen) != null

    /** The stack after selecting [pane] (strip tap, swipe, deck bar). */
    fun select(stack: List<Screen>, pane: Pane): List<Screen> {
        val top = stack.lastOrNull() ?: return listOf(root(pane))
        if (paneOf(top) == pane) return stack
        return if (isSurface(top)) listOf(root(pane)) else stack + root(pane)
    }

    /** What a system Back does from [stack]. */
    sealed interface Back {
        /** A pushed page closes; the screen below it shows. */
        data object Pop : Back
        /** Panes are flat: Back goes to the home pane (the stack becomes that one screen). */
        data class To(val stack: List<Screen>) : Back
        /** Already home: ask before leaving the app. */
        data object ConfirmExit : Back
    }

    /** The pane Back returns to: Now Playing while something is queued, else Library. */
    fun home(hasPlayback: Boolean): Pane = if (hasPlayback) Pane.Now else Pane.Library

    /**
     * Back, in order: pop a pushed page (a detail page shows its parent first), then from any other
     * pane go to [home], then, on the home pane, ConfirmExit.
     */
    fun back(stack: List<Screen>, hasPlayback: Boolean): Back {
        if (stack.size > 1) return Back.Pop
        val home = home(hasPlayback)
        val top = stack.lastOrNull()
        return if (top == root(home)) Back.ConfirmExit else Back.To(listOf(root(home)))
    }
}

/**
 * Pane host: this app's five panes in the generic [HudPaneScaffold]. The route lives in the
 * ViewModel ([AppUi.stack]), so the pane survives rotation. The deck bar is one persistent instance
 * under the pager; it slides away as the pager reaches NOW and back as it leaves.
 */
@Composable
fun PaneHost(
    pane: Pane,
    ui: AppUi,
    lib: Library,
    playlists: List<PlaylistView>,
    player: PlayerUi,
    eq: EqUi?,
    hasRoot: Boolean,
    a: OniActions,
    themeState: ChromekitThemeState?,
    extras: OniExtras,
    lists: List<ListSummary>? = null,
) {
    val items = remember { Pane.entries.map { HudStripItem(it.label, it.number, it.segment) } }
    val position = LocalPlaybackPosition.current
    HudPaneScaffold(
        items = items,
        selected = pane.ordinal,
        onSelect = { if (BuildConfig.FRAME_LOG) UiDiag.mark("TAB " + Pane.entries[it].label); a.selectPane(Pane.entries[it]) },
        deckBar = if (player.hasItem) deckBarState(player, ui.playContext, a, position?.let { s -> { s.longValue } }) else null,
        deckHiddenOnPage = Pane.Now.ordinal,
        onDeckOpen = { a.selectPane(Pane.Now) },
        footer = if (LocalLandscape.current) null else ({ NowHint(a) }),
    ) { page ->
        val p = Pane.entries[page]
        val screen = if (p == pane) ui.screen else Nav.root(p)
        when (screen) {
            Screen.Settings -> SettingsScreen(ui, lib, a, themeState)
            Screen.Playlists -> PlaylistsScreen(playlists, a, ui, lib, extras, player, lists)
            Screen.NowPlaying -> NowPlayingScreen(player, a, ui, lib, extras)
            Screen.Queue -> QueueScreen(player, a)
            Screen.Eq -> EqScreen(eq, a)
            else -> BrowseScreen(ui, lib, hasRoot, a)
        }
    }
}

/** NOW has no deck bar: a slim hint with the neighbouring panes (tap to go) and pager pips. */
@Composable
private fun NowHint(a: OniActions) {
    val t = CybrTheme.tokens
    val style = t.type.data.copy(fontSize = 9.5.sp, letterSpacing = 1.sp)
    Row(
        Modifier.fillMaxWidth().height(40.dp).padding(horizontal = t.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val left = rememberHudPress()
        Box(Modifier.height(40.dp).hudPress(left, true, Role.Button) { a.selectPane(Pane.Lists) }.semantics { contentDescription = "Previous pane, lists" }, contentAlignment = Alignment.CenterStart) {
            Text("< LISTS", style = style, color = t.colors.cyanDim)
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pane.entries.forEach { p -> Box(Modifier.width(14.dp).height(3.dp).drawBehind { drawRect(if (p == Pane.Now) t.colors.cyan else t.colors.redDeep) }) }
        }
        Spacer(Modifier.weight(1f))
        val right = rememberHudPress()
        Box(Modifier.height(40.dp).hudPress(right, true, Role.Button) { a.selectPane(Pane.Queue) }.semantics { contentDescription = "Next pane, queue" }, contentAlignment = Alignment.CenterEnd) {
            Text("QUEUE >", style = style, color = t.colors.cyanDim)
        }
    }
}

/**
 * System Back as a pure step, so tests can drive it: an open dialog closes, then the export sheet,
 * then unsaved edits ask before they go, then [Nav.back] (pop, home pane, exit prompt).
 */
fun AppUi.afterBack(hasPlayback: Boolean): AppUi = when {
    dialog != null -> copy(dialog = null)
    export != null -> copy(export = null)
    screen is Screen.TagEditor && editor?.dirty == true -> copy(dialog = Dialog.DiscardEdits)
    screen == Screen.CreateName && create.dirty -> copy(dialog = Dialog.DiscardEdits)
    screen == Screen.CreateTracks && create.targetId != null && create.selected.isNotEmpty() -> copy(dialog = Dialog.DiscardEdits)
    else -> when (val r = Nav.back(stack, hasPlayback)) {
        Nav.Back.Pop -> popped()
        is Nav.Back.To -> copy(stack = r.stack)
        Nav.Back.ConfirmExit -> copy(dialog = Dialog.ExitConfirm)
    }
}

/** The page below the top one, with the leaving page's editor / create state dropped. */
fun AppUi.popped(): AppUi {
    if (stack.size <= 1) return this
    val leaving = screen
    return copy(
        stack = stack.dropLast(1),
        editor = if (leaving is Screen.TagEditor) null else editor,
        create = if (leaving == Screen.CreateName || (leaving == Screen.CreateTracks && create.targetId != null)) CreateUi() else create,
    )
}

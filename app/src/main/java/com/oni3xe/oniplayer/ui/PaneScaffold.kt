package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.CybrTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Command Strip nav: the three generic pieces (strip, deck bar, pane scaffold). They know nothing
 * about this app (no pane names, no music): the app passes items, the route and a state for the
 * deck bar. They are written to move into ChromeKit as HudCommandStrip / HudDeckBar / HudPaneScaffold.
 */

/**
 * False inside a pane the pager keeps composed while it is off screen: animations there stop, so a hidden Now
 * Playing page does not keep ticking its visualizer clock or art glitch.
 */
val LocalPaneActive = staticCompositionLocalOf { true }

/** True inside a [HudPaneScaffold] page: [Page] drops its header and dock (the strip and the deck bar replace them). */
val LocalPane = staticCompositionLocalOf { false }

/** One segment of the strip: an optional index ("02") and a label. [contentDescription] is the accessibility name. */
data class HudStripItem(val label: String, val number: String? = null, val contentDescription: String = listOfNotNull(number, label).joinToString(" "))

/** Strip metrics (dp). */
object HudStripDefaults {
    val Height = 38.dp
    val SegmentHeight = 32.dp
    val Cut = 7.dp
    /** The selected segment is wider than the others by this weight. */
    const val SelectedWeight = 1.35f
}

/**
 * A thin numbered HUD strip: one cut-corner segment per item, the selected one cyan, wider and
 * underlined. Tap selects. Labels are never truncated.
 */
@Composable
fun HudCommandStrip(items: List<HudStripItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 6.dp).height(HudStripDefaults.Height),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val press = rememberHudPress()
                val look = cutLook(press, enabled = true, selected = on, filled = false)
                Box(
                    Modifier
                        .weight(if (on) HudStripDefaults.SelectedWeight else 1f)
                        .height(HudStripDefaults.Height)
                        .semantics {
                            contentDescription = item.contentDescription
                            this.selected = on
                        }
                        .hudPress(press, true, Role.Tab) { onSelect(i) },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(HudStripDefaults.SegmentHeight).cutFrame(
                            HudStripDefaults.Cut,
                            if (on) t.colors.cyan else look.frame.copy(alpha = 0.7f),
                            if (on) t.colors.cyanDeep else t.colors.scrim.copy(alpha = 0.7f),
                            if (on) t.colors.cyan.copy(alpha = 0.5f) else look.glow,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (item.number != null) Text(item.number, style = t.type.data.copy(fontSize = 8.sp), color = t.colors.disabled, maxLines = 1, softWrap = false)
                            Text(
                                item.label.uppercase(),
                                style = t.type.label.copy(fontSize = 11.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                                color = if (on) t.colors.cyanBright else look.content,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (on) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp).height(2.dp).drawBehind {
                                drawRect(t.colors.cyan.copy(alpha = 0.35f), Offset(0f, -1.dp.toPx()), Size(size.width, size.height + 2.dp.toPx()))
                                drawRect(t.colors.cyan)
                            },
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp).height(1.dp).drawBehind { drawRect(t.colors.redDeep) })
    }
}

/** A round-less icon button on the deck bar. [glyph] draws in the colour it is given. */
class HudDeckAction(
    val contentDescription: String,
    val onClick: () -> Unit,
    val filled: Boolean = false,
    val width: Dp = 44.dp,
    val glyph: DrawScope.(Color) -> Unit,
)

/**
 * What the deck bar shows. [leading] is any composable (a cover, an avatar, an icon); it gets a square
 * slot as tall as the bar, flush left. [progress] 0..1 draws the dashed line under the text; [hint]
 * is a tiny label at the end of the first line ("^ EXPAND").
 */
class HudDeckBarState(
    val title: String,
    val subtitle: String? = null,
    val eyebrow: String? = null,
    val progress: Float? = null,
    val hint: String? = null,
    val leading: (@Composable () -> Unit)? = null,
    val actions: List<HudDeckAction> = emptyList(),
    val contentDescription: String = "Deck bar",
    /** Read lazily by the bar, so a ticking value redraws only the bar's eyebrow, never the screen that built the state. */
    val eyebrowNow: (() -> String?)? = null,
    /** Read in the bar's draw phase: a ticking progress redraws the dashes only. */
    val progressNow: (() -> Float?)? = null,
)

/** Rail metrics (dp), the landscape twin of [HudStripDefaults]. */
object HudRailDefaults {
    val Width = 98.dp
    val Cut = 7.dp
}

/**
 * The strip turned on its side for landscape: one cut-corner segment per item stacked down the left edge, the selected
 * one cyan with a bar on its inner edge. Tap selects. The labels are the strip's, never truncated.
 */
@Composable
fun HudCommandRail(items: List<HudStripItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Row(modifier.fillMaxHeight()) {
        Column(
            Modifier.width(HudRailDefaults.Width).fillMaxHeight().padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val press = rememberHudPress()
                val look = cutLook(press, enabled = true, selected = on, filled = false)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = item.contentDescription
                            this.selected = on
                        }
                        .hudPress(press, true, Role.Tab) { onSelect(i) },
                ) {
                    Box(
                        Modifier.fillMaxSize().cutFrame(
                            HudRailDefaults.Cut,
                            if (on) t.colors.cyan else look.frame.copy(alpha = 0.7f),
                            if (on) t.colors.cyanDeep else t.colors.scrim.copy(alpha = 0.7f),
                            if (on) t.colors.cyan.copy(alpha = 0.5f) else look.glow,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (item.number != null) Text(item.number, style = t.type.data.copy(fontSize = 8.sp), color = t.colors.disabled, maxLines = 1, softWrap = false)
                            Text(
                                item.label.uppercase(),
                                style = t.type.label.copy(fontSize = 11.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                                color = if (on) t.colors.cyanBright else look.content,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (on) {
                        Box(
                            Modifier.align(Alignment.CenterEnd).fillMaxHeight(0.6f).padding(vertical = 0.dp).width(2.dp).drawBehind {
                                drawRect(t.colors.cyan.copy(alpha = 0.35f), Offset(-1.dp.toPx(), 0f), Size(size.width + 2.dp.toPx(), size.height))
                                drawRect(t.colors.cyan)
                            },
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxHeight().padding(vertical = 2.dp).width(1.dp).drawBehind { drawRect(t.colors.redDeep) })
    }
}

/** Deck bar metrics (dp). The bar is [Height] tall including its 1dp frame and sits [InsetH] / [InsetV] inside the window. */
object HudDeckDefaults {
    val Height = 76.dp
    val InsetH = 8.dp
    val InsetV = 6.dp
    val Cut = 10.dp
    val ProgressHeight = 3.dp
    val ProgressInset = 12.dp

    /** Full height of the bar in the layout: its own height plus the vertical inset. */
    val Slot = Height + InsetV * 2

    /** Sideways (landscape) the bar is this tall, with [CompactInsetV] above and below. */
    val CompactHeight = 56.dp
    val CompactInsetV = 4.dp
}

/**
 * The deck bar: a framed, cut-corner bar docked at the bottom. [HudDeckBarState.leading] flush left
 * (clipped to the cut), eyebrow / title / subtitle, up to a few [HudDeckAction]s, and a dashed
 * progress line inset from both ends. Tap [onOpen]; a swipe up calls [onSwipeUp] (default [onOpen]).
 */
@Composable
fun HudDeckBar(state: HudDeckBarState, onOpen: () -> Unit, modifier: Modifier = Modifier, onSwipeUp: (() -> Unit)? = null) {
    val t = CybrTheme.tokens
    val press = rememberHudPress()
    val density = LocalDensity.current
    var dragged by remember { mutableFloatStateOf(0f) }
    val swipe = rememberDraggableState { dy -> dragged += dy }
    val up by rememberUpdatedState(onSwipeUp ?: onOpen)
    // Sideways the bar is shorter: no eyebrow or hint line, a smaller cover, tighter insets.
    val compact = LocalLandscape.current
    val barHeight = if (compact) HudDeckDefaults.CompactHeight else HudDeckDefaults.Height
    val inner = barHeight - 2.dp
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = HudDeckDefaults.InsetH, vertical = if (compact) HudDeckDefaults.CompactInsetV else HudDeckDefaults.InsetV)
            .height(barHeight)
            .cutFrame(HudDeckDefaults.Cut, t.colors.redDim, t.colors.scrim.copy(alpha = 0.85f))
            .padding(1.dp)
            .clip(CutShape(HudDeckDefaults.Cut - 1.dp))
            .draggable(
                swipe,
                Orientation.Vertical,
                onDragStarted = { dragged = 0f },
                onDragStopped = { v -> if (dragged < -with(density) { 24.dp.toPx() } || v < -800f) up() },
            )
            .hudPress(press) { onOpen() }
            .semantics { contentDescription = state.contentDescription },
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(inner)) { state.leading?.invoke() }
            Column(
                Modifier.weight(1f).padding(start = t.spacing.l, end = t.spacing.s, top = if (compact) 3.dp else 8.dp, bottom = if (compact) 9.dp else 14.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                if (!compact) DeckEyebrow(state)
                Text(state.title, style = t.type.title.copy(fontSize = 16.sp), color = t.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.subtitle != null) Text(state.subtitle.uppercase(), style = t.type.caption.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(end = t.spacing.m), horizontalArrangement = Arrangement.spacedBy(t.spacing.s), verticalAlignment = Alignment.CenterVertically) {
                state.actions.forEach { act ->
                    CutIconButton(act.contentDescription, DpSize(act.width, if (compact) 36.dp else 40.dp), 7.dp, Modifier.padding(top = if (compact) 3.dp else 8.dp), filled = act.filled, onClick = act.onClick, glyph = act.glyph)
                }
            }
        }
        // The hint sits over the actions' column, above the buttons, so it never shares a line with the text.
        if (state.hint != null && !compact) Text(state.hint, style = t.type.data.copy(fontSize = 8.sp), color = t.colors.cyanDim, maxLines = 1, softWrap = false, modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = t.spacing.m))
        if (state.progress != null || state.progressNow != null) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = inner + HudDeckDefaults.ProgressInset, end = HudDeckDefaults.ProgressInset, bottom = 5.dp)
                    .height(HudDeckDefaults.ProgressHeight)
                    .drawBehind {
                        val f = (state.progressNow?.invoke() ?: state.progress ?: 0f).coerceIn(0f, 1f)
                        val dash = 6.dp.toPx()
                        val gap = 2.dp.toPx()
                        var x = 0f
                        while (x < size.width) {
                            drawRect(if (x < size.width * f) t.colors.red else t.colors.redDeep, Offset(x, 0f), Size(minOf(dash, size.width - x), size.height))
                            x += dash + gap
                        }
                    },
            )
        }
    }
}

/** The deck bar's first line. It reads [HudDeckBarState.eyebrowNow] here, so a tick recomposes only this text. */
@Composable
private fun DeckEyebrow(state: HudDeckBarState) {
    val t = CybrTheme.tokens
    val text = state.eyebrowNow?.invoke() ?: state.eyebrow
    if (text != null) Text(text, style = t.type.data.copy(fontSize = 9.sp), color = t.colors.cyanDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Shared-transition maths, pure. */
object HudDeckTransition {
    /**
     * How present the deck bar is while the pager is at [position] (page + offset fraction): 0 on
     * [hiddenPage], 1 one page away or more; null [hiddenPage] means always 1.
     */
    fun visible(position: Float, hiddenPage: Int?): Float = if (hiddenPage == null) 1f else abs(position - hiddenPage).coerceIn(0f, 1f)

    /** Height of the bottom slot: the footer's when the deck is hidden, the deck's when fully shown, linear between. */
    fun slotHeight(visible: Float, deckPx: Int, footerPx: Int): Int = (footerPx + (deckPx - footerPx) * visible.coerceIn(0f, 1f)).roundToInt()
}

/**
 * The bottom slot of the scaffold. ONE deck bar and ONE footer live here, outside the pager. The
 * slot's height, and the deck's offset and alpha, follow [visible] (read at layout time, so a swipe
 * does not recompose): the deck slides in from below as the pager leaves [HudPaneScaffold]'s hidden
 * page and out again as it returns; the footer does the opposite in the same space.
 */
@Composable
private fun DeckSlot(visible: () -> Float, deck: (@Composable () -> Unit)?, footer: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    val deckOn = deck != null
    val footerOn = footer != null
    val showDeck by remember(deckOn) { derivedStateOf { deckOn && visible() > 0f } }
    val showFooter by remember(footerOn) { derivedStateOf { footerOn && visible() < 1f } }
    Layout(
        content = {
            if (showDeck) Box(Modifier.layoutId("deck")) { deck?.invoke() }
            if (showFooter) Box(Modifier.layoutId("footer")) { footer?.invoke() }
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, c ->
        val v = visible().coerceIn(0f, 1f)
        val loose = Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, minHeight = 0, maxHeight = Constraints.Infinity)
        val d = measurables.firstOrNull { it.layoutId == "deck" }?.measure(loose)
        val f = measurables.firstOrNull { it.layoutId == "footer" }?.measure(loose)
        val dh = d?.height ?: 0
        val fh = f?.height ?: 0
        layout(c.maxWidth, HudDeckTransition.slotHeight(v, dh, fh)) {
            // The deck rises from below as it appears; the footer sinks the other way in the same space.
            d?.placeRelativeWithLayer(0, ((1f - v) * dh).roundToInt()) { alpha = v }
            f?.placeRelativeWithLayer(0, (v * fh).roundToInt()) { alpha = 1f - v }
        }
    }
}

/**
 * Pane scaffold: [HudCommandStrip] on top, [content] for each item in a swipeable pager, and the
 * bottom slot. The app owns [selected] (its route, so it survives rotation); a settled swipe calls
 * [onSelect], a [selected] change animates the pager (a jump under reduce motion). [deckBar] is the
 * persistent deck bar (null = none); it is hidden on [deckHiddenOnPage], where [footer] takes its place.
 * [swipeEnabled] false keeps the strip taps but stops page swipes (for panes with sideways gestures).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HudPaneScaffold(
    items: List<HudStripItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    deckBar: HudDeckBarState? = null,
    deckHiddenOnPage: Int? = null,
    onDeckOpen: () -> Unit = {},
    swipeEnabled: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable (page: Int) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val pager = rememberPagerState(initialPage = selected.coerceIn(0, items.lastIndex)) { items.size }
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(selected) {
        if (pager.currentPage != selected) {
            if (reduce) pager.scrollToPage(selected) else pager.animateScrollToPage(selected)
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p -> if (p != current) select(p) }
    }
    val hidden by rememberUpdatedState(deckHiddenOnPage)
    val visible: () -> Float = { HudDeckTransition.visible(pager.currentPage + pager.currentPageOffsetFraction, hidden) }
    val pages: @Composable ColumnScope.() -> Unit = {
        HorizontalPager(
            state = pager, modifier = Modifier.fillMaxWidth().weight(1f), userScrollEnabled = swipeEnabled, key = { it },
            // Every pane stays composed and laid out, off screen too, so opening a pane shows it as it was instead of
            // composing and measuring its whole list again. Hidden panes are paused (see [LocalPaneActive]).
            beyondViewportPageCount = (items.size - 1).coerceAtLeast(0),
        ) { page ->
            val active = page == pager.settledPage || page == pager.targetPage || page == pager.currentPage
            // A pane kept composed off screen is neither drawn nor reachable: hidden from accessibility services and tests.
            Box(if (active) Modifier else Modifier.clearAndSetSemantics {}) {
                CompositionLocalProvider(LocalPane provides true, LocalPaneActive provides active) { content(page) }
            }
        }
        DeckSlot(
            visible = visible,
            deck = deckBar?.let { s -> { HudDeckBar(s, onDeckOpen) } },
            footer = footer,
        )
    }
    if (LocalLandscape.current) {
        // Sideways: the strip becomes a rail on the left, so the pages and the deck bar get the full height.
        Row(modifier.fillMaxSize()) {
            HudCommandRail(items, selected, onSelect)
            Column(Modifier.weight(1f).fillMaxHeight()) { pages() }
        }
    } else {
        Column(modifier.fillMaxSize()) {
            HudCommandStrip(items, selected, onSelect)
            pages()
        }
    }
}

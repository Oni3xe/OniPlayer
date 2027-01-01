package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.Image
import com.oni3xe.oniplayer.data.EqCurve
import com.oni3xe.oniplayer.data.EqBackend
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudWindowButtonRow
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.systemReduceMotion
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.playback.VisualFeed
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudForm
import com.oni3xe.chromekit.HudFormRow
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudWindowButton
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.hudPanel
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.ChromekitToggleRow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.EqSettings
import com.oni3xe.oniplayer.playback.EqUi

private fun repeatLabel(mode: Int) = when (mode) {
    1 -> "Rpt 1"
    2 -> "Rpt all"
    else -> "Rpt off"
}

private fun repeatCaption(mode: Int) = when (mode) {
    1 -> "RPT-1"
    2 -> "RPT-ALL"
    else -> "RPT-OFF"
}

/** Codec label from the file name (FLAC, MP3, ...). */
private fun codecOf(fileName: String?) = fileName?.substringAfterLast('.', "")?.uppercase()?.ifEmpty { null }

/** Average bitrate from size and duration, in kbps (0 when unknown). */
fun averageKbps(sizeBytes: Long, durationMs: Long): Int = if (sizeBytes <= 1 || durationMs <= 0) 0 else (sizeBytes * 8 / durationMs).toInt()

/**
 * What the deck bar shows for the player: cover, state + elapsed + list context, title, artist, a
 * play/pause and a next button, the dashed progress. The bar itself is the generic [HudDeckBar].
 */
fun deckBarState(p: PlayerUi, context: PlayContext?, a: OniActions, position: (() -> Long)? = null): HudDeckBarState {
    // The tick is read lazily (by the bar's own eyebrow text and its draw lambda), never while building the state.
    val now = position ?: { p.positionMs }
    val tail = context?.let { " · " + it.label.uppercase() } ?: ""
    return HudDeckBarState(
    title = p.title,
    subtitle = p.artist,
    eyebrow = (if (p.isPlaying) "> PLAYING" else "|| PAUSED") + " · " + formatClock(p.positionMs) + tail,
    progress = SeekMath.fractionOf(p.positionMs, p.durationMs),
    eyebrowNow = { (if (p.isPlaying) "> PLAYING" else "|| PAUSED") + " · " + formatClock(now()) + tail },
    progressNow = { SeekMath.fractionOf(now(), p.durationMs) },
    hint = "^ EXPAND",
    leading = { AlbumArt(p.uri, Modifier.fillMaxSize(), maxPx = 192) },
    actions = listOf(
        HudDeckAction(if (p.isPlaying) "Pause" else "Play", a::togglePlay, filled = true, width = 48.dp) { c -> if (p.isPlaying) glyphPause(c) else glyphPlay(c) },
        HudDeckAction("Next track", a::next, width = 40.dp) { c -> glyphNext(c) },
    ),
    )
}

/** The deck bar under browse-type detail pages (the panes share one bar, see [PaneHost]); tap or swipe up opens NOW. */
@Composable
fun MiniPlayer(p: PlayerUi, a: OniActions, context: PlayContext? = null) {
    val position = LocalPlaybackPosition.current
    HudDeckBar(deckBarState(p, context, a, position?.let { s -> { s.longValue } }), onOpen = { a.selectPane(Pane.Now) })
}

/**
 * Now Playing (design 01 / 02): album art flush to the window's left edge with the spectrum fanning
 * out of it, big title with the favourite diamond, tech line, the waveform seek bar, chamfered
 * transport (shuffle, prev, play/pause, next, repeat), +LIST / QUEUE / EQ / TAGS and Up Next.
 * Paused dims the art, stamps it PAUSED and freezes the spectrum.
 */
@Composable
fun NowPlayingScreen(p: PlayerUi, a: OniActions, ui: AppUi = AppUi(), lib: Library = Library(emptyList()), extras: OniExtras = OniExtras()) {
    val t = CybrTheme.tokens
    val paused = !p.isPlaying
    val queuePos = if (p.queue.isNotEmpty() && p.index >= 0) "%02d/%02d".format(p.index + 1, p.queue.size) else "--/--"
    val inPane = LocalPane.current
    Page(
        "Now playing",
        dock = { BackDock(a) },
        showStatus = false,
        status = {
            val ctx = ui.playContext?.label?.uppercase()
            if (paused && p.hasItem) Text("■ STANDBY", style = t.type.data, color = t.colors.textMuted, maxLines = 1)
            Text("Q " + queuePos + (if (ctx != null && !paused) " · $ctx" else ""), style = t.type.data, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
    ) {
        if (!p.hasItem) {
            HudEmptyState("QUEUE EMPTY", Modifier.fillMaxSize()); return@Page
        }
        val reduce = LocalReduceMotion.current || systemReduceMotion()
        val track = p.current
        val fav = p.uri?.let { extras.stats[it]?.favourite } == true
        val landscape = LocalLandscape.current
        val band: @Composable () -> Unit = {
            // Art + spectrum band. The page starts right under the tab strip, so the band area's top-right corner is
            // where the tab bar's bottom meets the right frame edge: the top band ends there. The status line sits on
            // the art's top-left corner; the fan starts under the art, which is drawn on top of it.
            var pickerOpen by remember { mutableStateOf(false) }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Sideways the band has a fixed height: the art (and its caption) must fit in it.
                val art = minOf(maxWidth * (if (landscape) 0.62f else 0.60f), 400.dp, if (maxHeight < Dp.Infinity) (maxHeight - 56.dp).coerceAtLeast(96.dp) else 400.dp)
                val fanW = maxWidth - art
                val live = extras.visual.live && !paused && !reduce
                val mode = when {
                    paused -> SpectrumMode.Frozen
                    live -> SpectrumMode.Live
                    reduce -> SpectrumMode.Still
                    else -> SpectrumMode.Simulated
                }
                // Nothing below reads the feed or the clock while composing: the visualizers read them in their draw
                // lambdas ([VizFrame]), so a feed frame or clock tick redraws the visualizer and recomposes nothing.
                val clock = rememberSpectrumClock(running = mode == SpectrumMode.Simulated, pinnedMs = extras.frameMs, paneActive = LocalPaneActive.current)
                val vis = extras.visual
                val frame = remember(vis.levelsNow, vis.levels, clock) { VizFrame(liveNow = { vis.latest() }, clockNow = { clock.longValue }) }
                val style = vis.style
                val liveTag = if (mode == SpectrumMode.Live) "LIVE" else if (mode == SpectrumMode.Simulated) "SIM" else null
                val label = when (style) {
                    VizStyle.Glow -> "GLOW · " + (liveTag ?: if (mode == SpectrumMode.Frozen) "FROZEN" else "STILL")
                    VizStyle.WaveOutline -> "WAVEFORM · OUTLINE · " + (liveTag ?: if (mode == SpectrumMode.Frozen) "FROZEN" else "STILL")
                    VizStyle.WaveBars -> "WAVEFORM · BARS · " + (liveTag ?: if (mode == SpectrumMode.Frozen) "FROZEN" else "STILL")
                    VizStyle.HBars -> "HORIZONTAL BARS · " + (liveTag ?: if (mode == SpectrumMode.Frozen) "FROZEN" else "STILL")
                    VizStyle.None -> ""
                    VizStyle.Spectrum -> when (mode) {
                    SpectrumMode.Live -> "SPECTRUM · LIVE"
                    SpectrumMode.Frozen -> "SPECTRUM · FROZEN"
                    SpectrumMode.Still -> "SPECTRUM · STILL"
                    SpectrumMode.Simulated -> "SPECTRUM · SIM"
                    }
                }
                val density = LocalDensity.current
                var bandTop by remember { mutableFloatStateOf(0f) }
                var artTop by remember { mutableFloatStateOf(-1f) }
                var headerH by remember { mutableFloatStateOf(0f) }
                Column {
                    Box(Modifier.fillMaxWidth().onGloballyPositioned { bandTop = it.positionInRoot().y }) {
                        // Header clearance: the Q tail and slashes paint a few px below the row's measured bottom,
                        // so keep a gap that grows with the font scale, then start the art.
                        val gapDp = HEADER_GAP_DP.dp * density.fontScale.coerceAtLeast(1f)
                        val topDp = with(density) { headerH.toDp() } + gapDp
                        val cornerDp = if (inPane) 0f else with(density) { (bandTop - 0f) * 0f }
                        val fanMod = Modifier.fillMaxWidth().height(topDp + art)
                        when (style) {
                            VizStyle.Spectrum -> SpectrumFan(
                                frame, mode, 0f, topDp.value, art.value, cornerDp, label,
                                glow = mode != SpectrumMode.Frozen && mode != SpectrumMode.Still, modifier = fanMod,
                            )
                            VizStyle.Glow -> EdgeGlow(
                                frame, mode, topDp.value, art.value,
                                running = mode == SpectrumMode.Live, pinnedMs = extras.frameMs,
                                description = label, modifier = fanMod, paneActive = LocalPaneActive.current,
                            )
                            VizStyle.WaveOutline, VizStyle.WaveBars -> WaveVisual(
                                frame, mode, topDp.value, art.value, style == VizStyle.WaveOutline, fanMod,
                            )
                            VizStyle.HBars -> HorizontalBars(frame, mode, topDp.value, art.value, label, fanMod)
                            VizStyle.None -> Unit
                        }
                        // Tap target over the fan area (right of the art), also when the visualizer is None.
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 0.dp).width(fanW).height(topDp + art)
                                .clickable(onClickLabel = "Visualizer modes") { pickerOpen = true; a.vizReactiveTap() },
                        )
                        NowArt(
                            p, track?.fileName, paused,
                            Modifier.padding(top = topDp).size(art).onGloballyPositioned { artTop = it.positionInRoot().y },
                        )
                        // The status line has its own row between the tab bar and the art, aligned left, drawn over the fan.
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = 4.dp)
                                .onGloballyPositioned { headerH = it.size.height.toFloat() },
                            horizontalArrangement = Arrangement.spacedBy(t.spacing.m, Alignment.Start),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("// NOW PLAYING", style = t.type.data.copy(fontSize = 9.5.sp), color = t.colors.cyanDim, maxLines = 1)
                            val ctx = ui.playContext?.label?.uppercase()
                            if (paused) Text("■ STANDBY", style = t.type.data, color = t.colors.textMuted, maxLines = 1)
                            Text("Q " + queuePos + (if (ctx != null && !paused) " · $ctx" else ""), style = t.type.data, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    // The caption sits under the band, never on the bars.
                    Text(if (style == VizStyle.None) " " else label, style = t.type.data.copy(fontSize = 8.sp), color = if (paused) t.colors.disabled else t.colors.cyanDim, maxLines = 1, modifier = Modifier.align(Alignment.End).padding(top = 3.dp, end = t.spacing.l))
                }
            }
            if (pickerOpen) VizPicker(extras.visual.style, extras.visual, onPick = { a.setVizStyle(it); pickerOpen = false }, onRetry = a::vizRetryPermission, onClose = { pickerOpen = false })
            if (extras.visual.explain) MicExplain(a)
        }
        val quickBlock: @Composable () -> Unit = {
        // +LIST / QUEUE / EQ / TAGS (two rows of two when the right-hand pane is narrow)
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = if (landscape) 12.dp else 20.dp).padding(top = if (landscape) t.spacing.s else t.spacing.l)) {
            val small = t.type.label.copy(fontSize = if (landscape) 11.sp else 12.5.sp)
            val h = if (landscape) 30.dp else 34.dp
            val gap = if (landscape) 5.dp else 7.dp
            val quick: @Composable RowScope.(List<Int>) -> Unit = { ids ->
                ids.forEach { id ->
                    when (id) {
                        0 -> CutButton("+List", Modifier.weight(1f), height = h, style = small, contentDescription = "Add to playlist") { p.uri?.let { a.showDialog(Dialog.AddTo(listOf(it))) } }
                        1 -> CutButton("Queue", Modifier.weight(1f), height = h, style = small) { a.open(Screen.Queue) }
                        2 -> CutButton("EQ", Modifier.weight(1f), height = h, style = small, contentDescription = "Equalizer") { a.open(Screen.Eq) }
                        else -> CutButton("Tags", Modifier.weight(1f), height = h, style = small, contentDescription = "Edit tags", enabled = track != null) { p.uri?.let(a::openTags) }
                    }
                }
            }
            if (landscape && maxWidth < 300.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) { quick(listOf(0, 1)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) { quick(listOf(2, 3)) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) { quick(listOf(0, 1, 2, 3)) }
            }
        }
        }
        val details: @Composable ColumnScope.() -> Unit = {
            // Title block
            Column(Modifier.fillMaxWidth().padding(horizontal = if (landscape) 12.dp else 20.dp).padding(top = if (landscape) t.spacing.s else t.spacing.xl)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(t.spacing.l)) {
                    Text(
                        p.title.uppercase(), style = t.type.display.copy(fontSize = if (landscape) 22.sp else 32.sp, lineHeight = if (landscape) 24.sp else 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                        // Favourite titles: the kit gold token on Now Playing (lists keep the accent).
                        color = if (fav) t.colors.gold else t.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    p.uri?.let { uri ->
                        CutIconButton(
                            if (fav) "Remove from favourites" else "Add to favourites", if (landscape) DpSize(36.dp, 36.dp) else DpSize(44.dp, 44.dp), 7.dp,
                            selected = fav, state = if (fav) "Favourite" else "Not favourite", onClick = { a.toggleFavourite(uri) },
                        ) { c -> glyphDiamond(if (fav) t.colors.cyan else c, fav, t.colors.bg) }
                    }
                }
                Text(p.artist.uppercase(), style = t.type.title.copy(fontSize = if (landscape) 14.sp else 17.sp, letterSpacing = if (landscape) 1.6.sp else 2.4.sp, fontWeight = FontWeight.SemiBold), color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (landscape) 2.dp else 6.dp))
                Text(p.album, style = t.type.body, color = t.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val album = track?.let { lib.album(Library.albumKey(it)) }
                val bits = buildList {
                    codecOf(track?.fileName)?.let { add(it) }
                    track?.let { averageKbps(it.size, it.durationMs) }?.takeIf { it > 0 }?.let { add("$it KBPS") }
                    if (track != null && track.trackNo > 0) add("TRK " + "%02d".format(track.trackNo) + (album?.let { "/" + "%02d".format(it.tracks.size) } ?: ""))
                }
                if (bits.isNotEmpty()) Text(bits.joinToString("  ·  "), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.cyanDim, modifier = Modifier.padding(top = if (landscape) 2.dp else t.spacing.m))
            }
            NowSeek(p, a, paused)
            // Transport (352dp at full size; scaled down to fit narrow windows)
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = if (landscape) t.spacing.s else t.spacing.xl)) {
            val k = ((maxWidth - 16.dp) / 352.dp).coerceIn(if (landscape) 0.5f else 0.6f, 1f)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp * k, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.Top,
            ) {
                val small = DpSize(46.dp * k, 46.dp * k)
                val mid = DpSize(64.dp * k, 54.dp * k)
                CutIconButton(
                    "Shuffle", small, 7.dp, Modifier.padding(top = 12.dp), selected = p.shuffle, caption = "SHUF",
                    state = if (p.shuffle) "On" else "Off", onClick = a::toggleShuffle,
                ) { c -> glyphShuffle(c) }
                CutIconButton("Previous track", mid, 9.dp, Modifier.padding(top = 8.dp), onClick = a::previous) { c -> glyphPrev(c) }
                CutIconButton(
                    if (p.isPlaying) "Pause" else "Play", DpSize(96.dp * k, 70.dp * k), 13.dp * k,
                    filled = p.isPlaying, onClick = a::togglePlay,
                ) { c -> if (p.isPlaying) glyphPause(c) else glyphPlay(c) }
                CutIconButton("Next track", mid, 9.dp, Modifier.padding(top = 8.dp), onClick = a::next) { c -> glyphNext(c) }
                CutIconButton(
                    "Repeat", small, 7.dp, Modifier.padding(top = 12.dp), selected = p.repeat != 0, caption = repeatCaption(p.repeat),
                    state = repeatLabel(p.repeat), onClick = a::cycleRepeat,
                ) { c -> glyphRepeat(c, one = p.repeat == 1) }
            }
            }
            if (!landscape) quickBlock()
            UpNext(p, a, Modifier.padding(horizontal = 12.dp, vertical = t.spacing.l))
        }
        if (landscape) {
            // Sideways: art and visualizer on the left, the title, transport and queue access on the right.
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.weight(0.58f).fillMaxHeight()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) { band() }
                    quickBlock()
                    Spacer(Modifier.height(t.spacing.s))
                }
                Column(Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState())) { details() }
            }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                band()
                details()
            }
        }
    }
}

/**
 * The seek bar and the clock row. The position ticks twice a second, so it is read here (and only here), which keeps
 * the tick inside this small scope instead of recomposing the whole screen.
 */
@Composable
private fun NowSeek(p: PlayerUi, a: OniActions, paused: Boolean) {
    val t = CybrTheme.tokens
    var preview by remember { mutableStateOf<Float?>(null) }
    val dur = p.durationMs.coerceAtLeast(0)
    val position = LocalPlaybackPosition.current?.longValue ?: p.positionMs
    val frac = SeekMath.fractionOf(position, dur)
    WaveSeekBar(
        frac, seed = p.uri ?: "", paused = paused,
        onCommit = { f -> preview = null; if (dur > 0) a.seekTo(SeekMath.positionMs(f, dur)) },
        onDrag = { preview = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = t.spacing.s),
    )
    val shown = preview?.let { SeekMath.positionMs(it, dur) } ?: position
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(formatClock(shown), style = t.type.data, color = if (paused) t.colors.cyanDim else t.colors.cyan)
        Text((if (paused) "HOLD" else "" + SeekMath.percent(shown, dur) + "%") + " · " + (if (dur > 0) formatClock(dur) else "--:--"), style = t.type.data.copy(fontSize = 10.5.sp), color = t.colors.disabled)
        Text(if (dur > 0) "-" + formatClock(SeekMath.remainingMs(shown, dur)) else "--:--", style = t.type.data, color = t.colors.textMuted)
    }
}

/** The art square: embedded picture (dimmed + PAUSED stamp when paused), cyan corner bracket and a caption. */
@Composable
private fun NowArt(p: PlayerUi, fileName: String?, paused: Boolean, modifier: Modifier) {
    val t = CybrTheme.tokens
    Box(modifier.clip(CutShape(18.dp))) {
        AlbumArt(p.uri, Modifier.fillMaxSize().artFx(LocalArtFxFrame.current).drawWithContent {
            drawContent()
            if (paused) drawRect(Color.Black.copy(alpha = 0.55f))
        }, maxPx = 1024)
        Box(Modifier.fillMaxSize().drawBehind {
            val b = 1.dp.toPx()
            drawPath(cutPath(size, 18.dp.toPx(), b / 2), t.colors.red.copy(alpha = if (paused) 0.5f else 1f), style = Stroke(b))
            val o = 6.dp.toPx()
            val l = 12.dp.toPx()
            drawLine(t.colors.cyan, Offset(o + 10.dp.toPx(), o), Offset(o + 10.dp.toPx() + l, o), 1.5.dp.toPx())
        })
        val cap = listOfNotNull(p.current?.trackNo?.takeIf { it > 0 }?.let { "TRK %02d".format(it) }, codecOf(fileName)).joinToString(" // ")
        if (cap.isNotEmpty()) Text(cap, style = t.type.data.copy(fontSize = 7.5.sp), color = t.colors.cyanBright.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        if (paused) {
            Row(
                Modifier.align(Alignment.Center).cutFrame(8.dp, t.colors.red, Color.Black.copy(alpha = 0.78f)).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(Modifier.size(12.dp, 14.dp).drawBehind { glyphPause(t.colors.red) })
                Text("PAUSED", style = t.type.label.copy(fontSize = 16.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold), color = t.colors.red)
            }
        }
    }
}

/** Contextual RECORD_AUDIO rationale, shown on Now Playing until granted or dismissed. */
@Composable
private fun MicPrompt(a: OniActions, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    Column(
        modifier.fillMaxWidth().cutFrame(8.dp, t.colors.cyanDim, t.colors.cyanDeep.copy(alpha = 0.5f)).padding(t.spacing.l),
        verticalArrangement = Arrangement.spacedBy(t.spacing.m),
    ) {
        Text("LIVE SPECTRUM", style = t.type.label, color = t.colors.cyan)
        Text(
            "The bars can follow the music. Android files this under the microphone permission: OniPlayer only reads its own audio output, nothing is recorded, stored or sent. Without it you get the styled animation.",
            style = t.type.caption, color = t.colors.textMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            CutButton("Enable", selected = true, height = 34.dp, contentDescription = "Enable live spectrum", onClick = a::requestVisualizer)
            CutButton("Not now", height = 34.dp, contentDescription = "Keep the styled animation", onClick = a::dismissVisualizerPrompt)
        }
    }
}

@Composable
private fun UpNext(p: PlayerUi, a: OniActions, modifier: Modifier = Modifier) {
    val t = CybrTheme.tokens
    val next = p.queue.getOrNull(p.index + 1) ?: return
    val press = rememberHudPress()
    Row(
        modifier.fillMaxWidth().height(56.dp)
            .cutFrame(10.dp, t.colors.redDim, t.colors.scrim.copy(alpha = 0.55f))
            .hudPress(press) { a.open(Screen.Queue) }
            .semantics { contentDescription = "Up next: " + next.title }
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        AlbumArt(next.uri, Modifier.size(40.dp), maxPx = 96)
        Column(Modifier.weight(1f)) {
            Text("UP NEXT · " + "%02d/%02d".format(p.index + 2, p.queue.size), style = t.type.data.copy(fontSize = 9.5.sp, letterSpacing = 1.sp), color = t.colors.cyanDim)
            Text(next.title, style = t.type.title, color = t.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(12.dp, 16.dp).drawBehind { glyphChevron(t.colors.cyan) })
    }
}

@Composable
fun QueueScreen(p: PlayerUi, a: OniActions) {
    val t = CybrTheme.tokens
    // Dock: [ CLEAR ] [ BACK ].
    Page(
        "Queue ${p.queue.size}",
        dock = { BackDock(a, primary = HudDockAction("Clear", t.colors.error, a::clearQueue, enabled = p.queue.isNotEmpty(), contentDescription = "Clear queue")) },
        status = {
            // In the Command Strip the dock is gone: Clear moves up into the pane's status row.
            if (LocalPane.current) CutButton("Clear", height = 28.dp, cut = 5.dp, accent = t.colors.error, enabled = p.queue.isNotEmpty(), contentDescription = "Clear queue", onClick = a::clearQueue)
        },
    ) {
        if (p.queue.isEmpty()) {
            HudEmptyState("QUEUE EMPTY", Modifier.fillMaxSize()); return@Page
        }
        val keys = remember(p.queue) {
            val seen = HashMap<String, Int>()
            p.queue.map { e -> val n = seen.merge(e.uri, 1, Int::plus) ?: 1; "${e.uri}#$n" }
        }
        HudList(p.queue.indices.toList(), Modifier.fillMaxSize(), key = { keys[it] }, state = keptListState("queue"), scrollbar = true) { i ->
            val e = p.queue[i]
            val drag = remember { DragState() }
            OniRow(
                e.title,
                e.artist,
                trackUri = e.uri,
                modifier = drag.rowModifier,
                highlight = i == p.index,
                meta = if (i == p.index) ">>" else null,
                trailing = {
                    GlyphButton("X", "Remove from queue") { a.removeQueue(i) }
                    DragHandle(i, p.queue.size, drag, a::moveQueue)
                },
            ) { a.playQueueAt(i) }
        }
    }
}

/** Which EQ dialog is open (kept local to the screen). */
private sealed interface EqDialog {
    data object Save : EqDialog
    data class Rename(val name: String) : EqDialog
    data class Delete(val name: String) : EqDialog
}

@Composable
fun EqScreen(eq: EqUi?, a: OniActions) {
    val t = CybrTheme.tokens
    var dialog by remember { mutableStateOf<EqDialog?>(null) }
    Page("Equalizer", dock = { BackDock(a) }) {
        if (eq == null) {
            HudEmptyState("EQ UNAVAILABLE  //  START PLAYBACK", Modifier.fillMaxSize()); return@Page
        }
        val usable = eq.backend != EqBackend.Unavailable
        val land = LocalLandscape.current
        val graphOn = usable && eq.enabled
        val left: @Composable ColumnScope.(Dp) -> Unit = { graphH ->
            ChromekitToggleRow("Equalizer on (off = bypass)", eq.enabled) { a.eqEnabled(it) }
            ChromekitToggleRow("ReplayGain (peak-protected)", eq.replayGainEnabled) { a.replayGainEnabled(it) }
            val engine = when (eq.backend) {
                EqBackend.FloatDsp -> {
                    val status = when {
                        eq.bypassed -> "BYPASS · BIT-TRANSPARENT"
                        eq.headroomDb < -0.01f -> "HEADROOM %.1f dB · LIMITER ARMED".format(eq.headroomDb)
                        else -> "ACTIVE · 0.0 dB HEADROOM"
                    }
                    val rg = if (eq.replayGainEnabled && kotlin.math.abs(eq.replayGainActiveDb) >= 0.01f) {
                        " · RG %+.1f dB".format(eq.replayGainActiveDb)
                    } else ""
                    "ENGINE · 32-BIT FLOAT DSP · $status$rg"
                }
                EqBackend.Dynamics -> "ENGINE · 10-BAND CURVE"
                EqBackend.Legacy -> "ENGINE · DEVICE EQ (CURVE MAPPED)"
                EqBackend.Unavailable -> "ENGINE · NONE"
            }
            Text(engine, style = t.type.data.copy(fontSize = 9.5.sp), color = if (usable) t.colors.cyanDim else t.colors.error)
            if (!usable) {
                Text("!! EQ NOT AVAILABLE ON THIS DEVICE  //  NEITHER THE 10-BAND ENGINE NOR THE DEVICE EQUALIZER COULD BE OPENED", style = t.type.data, color = t.colors.error)
            }
            val selected = eq.customName ?: eq.curvePreset ?: "CUSTOM CURVE"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("CURVE · " + selected.uppercase() + if (eq.customName != null) " (CUSTOM)" else "", style = t.type.label, color = t.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (eq.modified) Text("* MODIFIED", style = t.type.data, color = t.colors.cyan)
            }
            Box(Modifier.fillMaxWidth()) {
                EqCurveGraph(eq.curve, graphOn, a::eqCurveBand, height = graphH)
                Row(Modifier.matchParentSize()) {
                    eq.curve.forEachIndexed { i, g -> EqBandSemantics(i, g, graphOn, a::eqCurveBand, Modifier.weight(1f).fillMaxSize()) }
                }
            }
        }
        val right: @Composable ColumnScope.() -> Unit = {
            val presetsDd: @Composable (Modifier) -> Unit = { m ->
                EqDropdown(
                    "PRESETS", eq.curvePreset ?: "PRESETS", EqCurve.PRESETS.map { it.first }, eq.curvePreset, graphOn, m,
                ) { a.eqSelectPreset(it) }
            }
            val customDd: @Composable (Modifier) -> Unit = { m ->
                EqDropdown(
                    "CUSTOM", eq.customName ?: "CUSTOM", eq.customs.map { it.name }, eq.customName, graphOn, m,
                    emptyText = "NO SAVED EQS YET",
                ) { a.eqSelectCustom(it) }
            }
            if (land) {
                presetsDd(Modifier.fillMaxWidth())
                customDd(Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                presetsDd(Modifier.weight(1f))
                customDd(Modifier.weight(1f))
            }
            val editBtns = listOf<@Composable (Modifier) -> Unit>(
                { m -> CutButton("Save as", m, fillCell = true, enabled = usable, contentDescription = "Save curve as a new custom EQ") { dialog = EqDialog.Save } },
                { m -> CutButton("Update", m, fillCell = true, enabled = usable && eq.customName != null && eq.modified, contentDescription = "Overwrite the selected custom EQ") { a.eqUpdateCustom() } },
                { m -> CutButton("Rename", m, fillCell = true, enabled = usable && eq.customName != null, contentDescription = "Rename the selected custom EQ") { eq.customName?.let { dialog = EqDialog.Rename(it) } } },
                { m -> CutButton("Delete", m, fillCell = true, enabled = usable && eq.customName != null, accent = t.colors.error, contentDescription = "Delete the selected custom EQ") { eq.customName?.let { dialog = EqDialog.Delete(it) } } },
            )
            if (land) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) { editBtns.take(2).forEach { it(Modifier.weight(1f)) } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) { editBtns.drop(2).forEach { it(Modifier.weight(1f)) } }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) { editBtns.forEach { it(Modifier.weight(1f)) } }
            if (!eq.enabled && usable) Text("EQ IS OFF  //  TURN IT ON TO EDIT THE CURVE", style = t.type.data.copy(fontSize = 9.5.sp), color = t.colors.textMuted)
            if (eq.presets.isNotEmpty()) {
                SectionLabel("Device presets")
                val names = eq.presets + "Custom"
                names.chunked(3).forEachIndexed { row, chunk ->
                    Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                        chunk.forEachIndexed { j, name ->
                            val idx = row * 3 + j
                            val value = if (idx == eq.presets.size) EqSettings.CUSTOM else idx
                            HudWindowButton(name, selected = eq.preset == value, enabled = eq.enabled, minWidth = 96.dp, onClick = { a.eqPreset(value) })
                        }
                    }
                }
            }
            if (eq.bands.isNotEmpty() && eq.backend == EqBackend.Legacy) {
                SectionLabel("Bands " + eq.bands.size)
                val span = (eq.maxLevel - eq.minLevel).coerceAtLeast(1)
                HudForm(labelWidth = 64.dp) {
                    eq.bands.forEachIndexed { bnd, band ->
                        HudFormRow(hz(band.centerHz)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                                HudSlider(
                                    fraction = (band.level - eq.minLevel).toFloat() / span,
                                    onCommit = { f -> a.eqBand(bnd, eq.minLevel + (f * span).toInt()) },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    description = hz(band.centerHz) + " band",
                                )
                                Text("%+.1f dB".format(band.level / 100f), style = t.type.data, color = t.colors.cyan, modifier = Modifier.width(72.dp))
                            }
                        }
                    }
                }
            }
        }
        if (land) {
            // Sideways: the toggle and the curve on the left, the presets, the saved EQs and the rest on the right.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val graphH = (maxHeight - 112.dp).coerceIn(110.dp, 230.dp)
                Row(Modifier.fillMaxSize().padding(horizontal = t.spacing.gutter, vertical = t.spacing.s), horizontalArrangement = Arrangement.spacedBy(t.spacing.l)) {
                    Column(Modifier.weight(1.15f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) { left(graphH) }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) { right() }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.gutter, vertical = t.spacing.s),
                verticalArrangement = Arrangement.spacedBy(t.spacing.m),
            ) {
                left(230.dp)
                right()
            }
        }
    }
    when (val d = dialog) {
        null -> Unit
        EqDialog.Save -> EqNameDialog("Save EQ as", "", "Save", { dialog = null }) { n -> a.eqSaveCustom(n).also { if (it == null) dialog = null } }
        is EqDialog.Rename -> EqNameDialog("Rename EQ", d.name, "Rename", { dialog = null }) { n -> a.eqRenameCustom(d.name, n).also { if (it == null) dialog = null } }
        is EqDialog.Delete -> EqConfirmDialog("Delete EQ?", "The saved EQ will be deleted. The current curve stays as it is.", "Delete", { dialog = null }) { a.eqDeleteCustom(d.name); dialog = null }
    }
}

/** HUD dropdown: a sharp button that opens an inline menu of [options] under it. */
@Composable
private fun EqDropdown(
    label: String,
    value: String,
    options: List<String>,
    selected: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    emptyText: String? = null,
    onPick: (String) -> Unit,
) {
    val t = CybrTheme.tokens
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        CutButton(
            label + " · " + value + if (open) "  ^" else "  v", Modifier.fillMaxWidth(), height = 36.dp, enabled = enabled, selected = open,
            contentDescription = label + " menu, " + value, onClick = { open = !open },
        )
        if (open) {
            Column(Modifier.fillMaxWidth().padding(top = 2.dp).cutFrame(6.dp, t.colors.cyanDim, hudPanelColor())) {
                if (options.isEmpty() && emptyText != null) Text(emptyText, style = t.type.data, color = t.colors.textMuted, modifier = Modifier.padding(t.spacing.m))
                options.forEach { o ->
                    val on = o == selected
                    Text(
                        (if (on) "> " else "  ") + o.uppercase(),
                        style = t.type.label.copy(fontSize = 12.5.sp),
                        color = if (on) t.colors.cyan else t.colors.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(o); open = false }.padding(horizontal = t.spacing.m, vertical = 9.dp)
                            .semantics { contentDescription = o; this.selected = on },
                    )
                }
            }
        }
    }
}

@Composable
private fun EqNameDialog(title: String, initial: String, ok: String, close: () -> Unit, onOk: (String) -> String?) {
    var name by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    ComposeDialog(onDismissRequest = close) {
        val t = CybrTheme.tokens
        Column(Modifier.fillMaxWidth().hudPanel().hudSolidPanel().padding(t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Text("// " + title.uppercase(), style = t.type.header, color = t.colors.red)
            HudTextField(value = name, onValueChange = { name = it.take(EqCurve.NAME_MAX + 1); error = null }, label = "Name", placeholder = "eq name", modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, style = t.type.data, color = t.colors.error) }
            HudWindowButtonRow(listOf(HudRowButton(ok, enabled = name.isNotBlank(), onClick = { error = onOk(name) }), HudRowButton("Back", onClick = close)))
        }
    }
}

@Composable
private fun EqConfirmDialog(title: String, text: String, ok: String, close: () -> Unit, onOk: () -> Unit) {
    ComposeDialog(onDismissRequest = close) {
        val t = CybrTheme.tokens
        Column(Modifier.fillMaxWidth().hudPanel().hudSolidPanel().padding(t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Text("// " + title.uppercase(), style = t.type.header, color = t.colors.red)
            Text(text, style = t.type.body, color = t.colors.text)
            HudWindowButtonRow(listOf(HudRowButton(ok, onClick = onOk), HudRowButton("Back", onClick = close)))
        }
    }
}

private fun hz(h: Int) = if (h >= 1000) "%.1fk".format(h / 1000f).replace(".0k", "k") else "$h"

const val MIC_EXPLAIN_TEXT =
    "Android calls this microphone access. OniPlayer only reads the audio it's playing to animate the visualizer. Nothing is recorded or sent."

/** Small HUD picker of visualizer modes, opened by tapping the fan. */
@Composable
private fun VizPicker(style: VizStyle, visual: VisualUi, onPick: (VizStyle) -> Unit, onRetry: () -> Unit, onClose: () -> Unit) {
    HudOverlayEffect()
    ComposeDialog(onDismissRequest = onClose) {
        val t = CybrTheme.tokens
        Column(
            Modifier.fillMaxWidth().hudPanel().hudSolidPanel().verticalScroll(rememberScrollState()).padding(t.spacing.l).semantics { contentDescription = "Visualizer modes" },
            verticalArrangement = Arrangement.spacedBy(t.spacing.s),
        ) {
            Text("// VISUALIZER", style = t.type.header, color = t.colors.red)
            // Sideways the modes sit in two columns, so the list and the Back button fit the short window.
            val columns = if (LocalLandscape.current) 2 else 1
            VizStyle.entries.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.l)) {
                    row.forEach { s ->
                        val on = s == style
                        val tag = if (s != VizStyle.None) (if (visual.live) "  · LIVE" else "  · SIM") else ""
                        Text(
                            (if (on) "> " else "  ") + s.label + tag,
                            style = t.type.label,
                            color = if (on) t.colors.cyan else t.colors.text,
                            modifier = Modifier.weight(1f).clickable { onPick(s) }.padding(vertical = 9.dp)
                                .semantics { contentDescription = s.label; selected = on },
                        )
                    }
                    if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                }
            }
            if (visual.denied && !visual.granted) {
                Text(
                    "Microphone access was denied: reactive modes run simulated. Tap to ask again.",
                    style = t.type.caption, color = t.colors.textMuted,
                    modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Ask for audio access again", onClick = onRetry).padding(vertical = 6.dp),
                )
            }
            HudWindowButtonRow(listOf(HudRowButton("Back", onClick = onClose)))
        }
    }
}

/** RECORD_AUDIO explanation, shown before the system prompt. */
@Composable
private fun MicExplain(a: OniActions) {
    HudOverlayEffect()
    ComposeDialog(onDismissRequest = a::vizExplainDismissed) {
        val t = CybrTheme.tokens
        Column(
            Modifier.fillMaxWidth().hudPanel().hudSolidPanel().padding(t.spacing.l),
            verticalArrangement = Arrangement.spacedBy(t.spacing.m),
        ) {
            Text("// LIVE VISUALIZER", style = t.type.header, color = t.colors.red)
            Text(MIC_EXPLAIN_TEXT, style = t.type.body, color = t.colors.text)
            HudWindowButtonRow(
                listOf(
                    HudRowButton("Continue", onClick = a::vizExplainAccepted),
                    HudRowButton("Not now", onClick = a::vizExplainDismissed),
                ),
            )
        }
    }
}

/** Gap between the Now Playing header row and the album art, scaled by font scale (min 1). */
internal const val HEADER_GAP_DP = 8f

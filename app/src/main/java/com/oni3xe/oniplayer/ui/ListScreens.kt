package com.oni3xe.oniplayer.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudSeparator
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.SmartList
import com.oni3xe.oniplayer.data.SmartPlaylists
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.export.ExportPlace
import com.oni3xe.oniplayer.export.PathMode
import com.oni3xe.oniplayer.export.PlaylistExporter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the Playlists page: a Room playlist or a smart list. */
data class ListSummary(
    val id: Long,
    val name: String,
    val tracks: List<Track>,
    val smart: SmartList? = null,
    val editedAt: Long = 0,
    val pinned: Boolean = false,
    val cover: Int = Playlist.COVER_MOSAIC,
    val note: String = "",
    val coverPath: String = "",
) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
}

/** Every list (user lists, then the two smart lists) from the current data. */
fun listSummaries(playlists: List<PlaylistView>, lib: Library, extras: OniExtras): List<ListSummary> {
    val mine = playlists.map { v ->
        ListSummary(v.playlist.id, v.playlist.name, v.items.mapNotNull { lib.byUri[it.trackUri] }, null, v.playlist.editedAt, v.playlist.pinned, v.playlist.cover, v.playlist.note, v.playlist.coverPath)
    }
    val smart = SmartList.entries.map { s -> ListSummary(s.id, s.title, SmartPlaylists.tracks(s, lib.tracks, extras.stats), smart = s) }
    return mine + smart
}

/** Filter and sort for the Playlists page (pinned float to the top in every view). */
fun visibleLists(all: List<ListSummary>, filter: ListFilter, sort: ListSort): List<ListSummary> {
    val f = when (filter) {
        ListFilter.All -> all
        ListFilter.Mine -> all.filter { it.smart == null }
        ListFilter.Smart -> all.filter { it.smart != null }
        ListFilter.Pinned -> all.filter { it.pinned }
    }
    val order = when (sort) {
        ListSort.Recent -> compareByDescending<ListSummary> { it.pinned }.thenByDescending { if (it.smart != null) Long.MAX_VALUE / 2 else it.editedAt }.thenBy { it.name.lowercase() }
        ListSort.Name -> compareByDescending<ListSummary> { it.pinned }.thenBy { it.name.lowercase() }
    }
    return if (sort == ListSort.Recent) {
        // Smart lists sit after the first two user lists (as in the design), not glued to the top.
        val sorted = f.sortedWith(order)
        val users = sorted.filter { it.smart == null }
        val smart = sorted.filter { it.smart != null }
        if (users.size <= 2) users + smart else users.take(2) + smart.take(1) + users.drop(2).take(1) + smart.drop(1) + users.drop(3)
    } else f.sortedWith(order)
}

/** Decoded playlist cover images, keyed by path, with the file stamp they were decoded from. */
object CoverCache {
    private class Entry(val stamp: Long, val size: Long, val image: ImageBitmap)
    private val cache = object : android.util.LruCache<String, Entry>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Entry) = value.image.width * value.image.height * 4
    }

    /** The cached cover for [path], or null. Memory only: no file access, safe on the main thread. */
    fun peek(path: String): ImageBitmap? = cache.get(path)?.image

    /** IO thread: the cover at [file], decoded again only when the file's stamp or size changed. */
    fun load(file: File): ImageBitmap? {
        val stamp = file.lastModified()
        val size = file.length()
        cache.get(file.path)?.let { if (it.stamp == stamp && it.size == size) return it.image }
        val img = runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
        if (img == null) cache.remove(file.path) else cache.put(file.path, Entry(stamp, size, img))
        return img
    }
}

/** 2x2 mosaic of the first four distinct albums, the glitch cover, or the picked image. */
@Composable
fun PlaylistCover(list: ListSummary, modifier: Modifier, coverDir: String? = null) {
    val t = CybrTheme.tokens
    val shape = t.shapes.chamfer
    when {
        list.cover == Playlist.COVER_GLITCH -> GlitchCover(list.name.hashCode(), modifier.clip(shape))
        list.cover == Playlist.COVER_IMAGE && coverDir != null -> {
            val file = if (list.coverPath.isNotEmpty()) File(list.coverPath) else File(coverDir, list.id.toString())
            // A decoded cover is kept in memory and drawn on the first frame; the file is only checked (and decoded
            // again if it changed) off the main thread, so reopening Lists never starts from the mosaic.
            val cached = remember(file.path) { CoverCache.peek(file.path) }
            val img by produceState(cached, file.path) {
                value = withContext(Dispatchers.IO) { CoverCache.load(file) } ?: cached
            }
            val i = img
            if (i != null) Image(i, contentDescription = "Playlist cover", contentScale = ContentScale.Crop, modifier = modifier.clip(shape)) else Mosaic(list.tracks, modifier)
        }
        else -> Mosaic(list.tracks, modifier)
    }
}

@Composable
private fun Mosaic(tracks: List<Track>, modifier: Modifier) {
    val t = CybrTheme.tokens
    val uris = remember(tracks) { tracks.distinctBy { Library.albumKey(it) }.take(4).map { it.uri } }
    if (uris.isEmpty()) { ArtPlaceholder(modifier); return }
    Column(modifier.clip(t.shapes.chamfer), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (r in 0..1) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (c in 0..1) {
                val u = uris.getOrNull((r * 2 + c) % uris.size)
                AlbumArt(u, Modifier.weight(1f).fillMaxHeight(), maxPx = 128)
            }
        }
    }
}

/** Generated cover: a striped sun over a perspective grid, seeded so each list keeps its look. */
@Composable
fun GlitchCover(seed: Int, modifier: Modifier) {
    val t = CybrTheme.tokens
    Canvas(modifier.semantics { contentDescription = "Generated cover" }) {
        var h = seed.toLong() and 4294967295L
        fun rnd(): Float { h = (h * 1103515245L + 12345L) and 2147483647L; return h / 2147483647f }
        drawRect(Brush.verticalGradient(listOf(t.colors.surface1, t.colors.redDeep.copy(alpha = 0.6f), t.colors.bg)))
        val horizon = size.height * (0.58f + rnd() * 0.08f)
        val r = size.width * (0.24f + rnd() * 0.08f)
        val cx = size.width * (0.35f + rnd() * 0.3f)
        val sun = Path().apply { addOval(androidx.compose.ui.geometry.Rect(cx - r, horizon - r, cx + r, horizon + r)) }
        clipRect(bottom = horizon) { drawPath(sun, t.colors.red) }
        var y = horizon - r * 0.5f
        var gap = r * 0.06f
        while (y < horizon) { drawRect(t.colors.surface1, Offset(cx - r, y), Size(2 * r, gap)); y += gap * 3; gap *= 1.25f }
        for (k in 0..8) {
            val gy = horizon + (size.height - horizon) * (k / 8f) * (k / 8f)
            drawLine(t.colors.cyan.copy(alpha = 0.35f), Offset(0f, gy), Offset(size.width, gy), 1f)
        }
        for (k in -6..6) drawLine(t.colors.cyan.copy(alpha = 0.3f), Offset(size.width / 2 + k * size.width * 0.06f, horizon), Offset(size.width / 2 + k * size.width * 0.3f, size.height), 1f)
        val glitchY = size.height * (0.2f + rnd() * 0.5f)
        drawRect(t.colors.cyan.copy(alpha = 0.25f), Offset(0f, glitchY), Size(size.width, 2.dp.toPx()))
        drawRect(t.colors.red.copy(alpha = 0.4f), Offset(size.width * rnd() * 0.5f, glitchY + 6.dp.toPx()), Size(size.width * 0.5f, 1.dp.toPx()))
    }
}

/** Playlists page (design 03): create / import, filters, sort, mosaic rows, smart lists in gold. */
@Composable
fun PlaylistsScreen(playlists: List<PlaylistView>, a: OniActions, ui: AppUi = AppUi(), lib: Library = Library(emptyList()), extras: OniExtras = OniExtras(), player: PlayerUi = PlayerUi(), cached: List<ListSummary>? = null) {
    val t = CybrTheme.tokens
    val all = cached ?: remember(playlists, lib, extras.stats) { listSummaries(playlists, lib, extras) }
    val shown = remember(all, ui.listFilter, ui.listSort) { visibleLists(all, ui.listFilter, ui.listSort) }
    Page(
        "Playlists",
        mini = true,
        dock = { BackDock(a) },
        status = { Text("%02d LISTS".format(all.size), style = t.type.data, color = t.colors.cyan) },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = t.spacing.l, vertical = t.spacing.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.l)) {
            CutButton("+ New list", filled = true, contentDescription = "New playlist") { a.startCreate() }
            CutButton("Import", contentDescription = "Import playlist file", onClick = a::importPlaylist)
            Spacer(Modifier.weight(1f))
            val press = rememberHudPress()
            Row(Modifier.hudPress(press) { a.setListSort(if (ui.listSort == ListSort.Recent) ListSort.Name else ListSort.Recent) }.semantics { contentDescription = "Sort by " + ui.listSort.label }.padding(vertical = 12.dp)) {
                Text("SORT › ", style = t.type.data, color = t.colors.textMuted)
                Text(ui.listSort.label.uppercase(), style = t.type.data, color = t.colors.cyan)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = t.spacing.l), horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            ListFilter.entries.forEach { f ->
                val n = when (f) {
                    ListFilter.All -> all.size
                    ListFilter.Mine -> all.count { it.smart == null }
                    ListFilter.Smart -> all.count { it.smart != null }
                    ListFilter.Pinned -> all.count { it.pinned }
                }
                val text = f.label + (if (f != ListFilter.Pinned) " %02d".format(n) else "")
                CutChip(text, ui.listFilter == f, Modifier.weight(chipWeight(text)), accent = if (f == ListFilter.Smart) t.colors.gold else null, contentDescription = f.label + " lists") { a.setListFilter(f) }
            }
        }
        val total = shown.sumOf { it.tracks.size }
        val rows = shown.map { ListEntry(it.id) { ListRowItem(it, a, ui, extras, player) } } +
            ListEntry("end") {
                Text(
                    "— END · %02d/%02d LISTS · %d TRK —".format(shown.size, all.size, total), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.disabled,
                    modifier = Modifier.fillMaxWidth().padding(vertical = t.spacing.xl), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        if (shown.isEmpty()) HudEmptyState(if (ui.listFilter == ListFilter.Pinned) "NOTHING PINNED  //  LONG-PRESS A LIST" else "NO PLAYLISTS", Modifier.fillMaxSize())
        else EntryList(rows, Modifier.padding(top = t.spacing.m), scrollKey = "lists")
    }
}

@Composable
private fun ListRowItem(l: ListSummary, a: OniActions, ui: AppUi, extras: OniExtras, player: PlayerUi) {
    val t = CybrTheme.tokens
    val live = player.isPlaying && ui.playContext?.listId == l.id
    val gold = l.smart != null
    HudListRow(
        title = (if (l.smart == SmartList.MostPlayed) "* " else "") + l.name,
        subtitle = "%d TRK · %s · %s".format(l.tracks.size, formatTime(l.durationMs), if (gold) "AUTO" else "EDIT " + ageLabel(extras.now, l.editedAt)) + (if (l.pinned) " · PINNED" else ""),
        selected = live,
        subtitleEllipsis = true,
        leading = { PlaylistCover(l, Modifier.size(56.dp), extras.coverDir) },
        trailing = {
            when {
                live -> HudBadge("> LIVE", t.colors.cyan)
                gold -> HudBadge("SMART", t.colors.gold)
            }
            Box(Modifier.size(12.dp, 16.dp).drawBehind { glyphChevron(if (live) t.colors.cyan else t.colors.red) })
        },
        onLongClick = if (l.smart == null) ({ a.showDialog(Dialog.PlaylistMenu(l.id, l.name)) }) else null,
        onClick = { a.open(Screen.PlaylistScreen(l.id)) },
    )
}

/** Playlist detail (backdrop of design 05): header, play / shuffle, + add / edit / export, the tracks. */
@Composable
fun PlaylistDetail(id: Long, playlists: List<PlaylistView>, lib: Library, a: OniActions, ui: AppUi = AppUi(), extras: OniExtras = OniExtras(), cached: List<ListSummary>? = null) {
    val t = CybrTheme.tokens
    val all = cached ?: remember(playlists, lib, extras.stats) { listSummaries(playlists, lib, extras) }
    val l = all.firstOrNull { it.id == id }
    val view = playlists.firstOrNull { it.playlist.id == id }
    var editing by remember(id) { mutableStateOf(ui.editPlaylistId == id) }
    Page(
        "Playlist",
        mini = true,
        dock = {},
        status = { Text("LISTS › " + (l?.name?.uppercase() ?: "-"), style = t.type.data, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) {
        if (l == null) { HudEmptyState("PLAYLIST GONE", Modifier.fillMaxSize()); return@Page }
        val context = PlayContext(l.name, l.id)
        val land = LocalLandscape.current
        val info: @Composable ColumnScope.() -> Unit = {
                        Text(if (l.smart != null) "PLAYLIST · SMART" else "PLAYLIST · MINE", style = t.type.data.copy(fontSize = 10.sp), color = if (l.smart != null) t.colors.gold else t.colors.textMuted)
                        Text(l.name.uppercase(), style = t.type.display.copy(fontSize = if (land) 20.sp else 28.sp, fontWeight = FontWeight.Bold), color = if (l.smart != null) t.colors.gold else t.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("%d TRK · %s".format(l.tracks.size, formatTime(l.durationMs)), style = t.type.data, color = t.colors.cyan)
                        val artists = l.tracks.map { it.artist }.distinct().size
                        Text((if (l.smart != null) "AUTO · " else "EDITED " + ageLabel(extras.now, l.editedAt) + " AGO · ") + artists + " ARTISTS", style = t.type.data.copy(fontSize = 10.sp), color = t.colors.textMuted)
                        if (l.note.isNotBlank()) Text(l.note, style = t.type.caption, color = t.colors.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val bars: @Composable ColumnScope.() -> Unit = {
                // Toolbar: every row is a set of equal-height cells that fill the width, edge to edge.
                HudToolbar {
                    CutButton("> Play", Modifier.weight(1.4f), filled = true, fillCell = true, enabled = l.tracks.isNotEmpty(), contentDescription = "Play") { a.playFrom(l.tracks, 0, context) }
                    CutButton("Shuf", Modifier.weight(1f), fillCell = true, enabled = l.tracks.isNotEmpty(), contentDescription = "Shuffle play") { a.playFrom(l.tracks.shuffled(), 0, context) }
                }
                HudToolbar {
                    if (l.smart == null) {
                        CutButton("+ Add", Modifier.weight(1f), bracket = false, fillCell = true, contentDescription = "Add tracks") { a.startAddTo(id) }
                        CutButton(if (editing) "Done" else "Edit", Modifier.weight(1f), bracket = false, fillCell = true, selected = editing, contentDescription = if (editing) "Done editing" else "Edit playlist") { editing = !editing }
                    }
                    CutButton("Export", Modifier.weight(1f), bracket = false, fillCell = true, selected = ui.export != null, accent = t.colors.cyan, contentDescription = "Export playlist") { a.openExport(id) }
                }
        }
        val editBars: @Composable ColumnScope.() -> Unit = {
                if (editing && view != null) {
                    HudToolbar {
                        CutButton("Rename", Modifier.weight(1f), fillCell = true, contentDescription = "Rename playlist") { a.showDialog(Dialog.Rename(id, view.playlist.name)) }
                        CutButton(if (l.pinned) "Unpin" else "Pin", Modifier.weight(1f), fillCell = true, contentDescription = if (l.pinned) "Unpin playlist" else "Pin playlist") { a.togglePin(id) }
                        CutButton("Delete", Modifier.weight(1f), fillCell = true, accent = t.colors.error, contentDescription = "Delete playlist") { a.showDialog(Dialog.ConfirmDelete(id, view.playlist.name)) }
                    }
                    SectionLabel(if (view.playlist.cover == Playlist.COVER_IMAGE) "Playlist image · custom" else "Playlist image · default")
                    HudToolbar {
                        CutButton("Choose image", Modifier.weight(1f), fillCell = true, contentDescription = "Choose playlist image") { a.pickPlaylistImage(id) }
                        CutButton("Reset to default art", Modifier.weight(1.4f), fillCell = true, enabled = view.playlist.cover == Playlist.COVER_IMAGE, contentDescription = "Reset to default art") { a.resetPlaylistImage(id) }
                    }
                }
        }
        val head: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(horizontal = t.spacing.l, vertical = if (land) t.spacing.m else t.spacing.l), verticalArrangement = Arrangement.spacedBy(if (land) t.spacing.m else t.spacing.l)) {
                if (land) {
                    // Sideways: the cover and the facts on the left, the toolbars on the right, so Play is on screen at once.
                    Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.xl)) {
                        PlaylistCover(l, Modifier.size(104.dp), extras.coverDir)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), content = info)
                        Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(t.spacing.m), content = bars)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.xl)) {
                        PlaylistCover(l, Modifier.size(132.dp), extras.coverDir)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), content = info)
                    }
                    bars()
                }
                editBars()
            }
        }
        val entries = buildList {
            add(ListEntry("head") { head() })
            if (l.tracks.isEmpty()) add(ListEntry("empty") { HudEmptyState(if (l.smart != null) "NOTHING YET  //  PLAY SOME MUSIC" else "EMPTY  //  + ADD OR LONG-PRESS A TRACK", Modifier.fillMaxWidth().height(120.dp)) })
            if (editing && view != null) {
                val rows = view.items.withIndex().filter { lib.byUri.containsKey(it.value.trackUri) }
                rows.forEach { (i, item) ->
                    add(ListEntry(item.id) {
                        val tr = lib.byUri.getValue(item.trackUri)
                        val drag = remember { DragState() }
                        OniRow(
                            "%02d  %s".format(i + 1, tr.title), tr.artist, modifier = drag.rowModifier, artUri = tr.uri, showArt = true, squareArt = true, trackUri = tr.uri,
                            trailing = {
                                GlyphButton("X", "Remove from playlist") { a.removePlaylistItem(id, item.id) }
                                DragHandle(i, view.items.size, drag) { from, to -> a.movePlaylistItem(id, from, to) }
                            },
                        ) { }
                    })
                }
            } else {
                l.tracks.forEachIndexed { i, tr ->
                    add(ListEntry("t$i:" + tr.uri) {
                        OniRow(
                            "%02d  %s".format(i + 1, tr.title), tr.artist, artUri = tr.uri, showArt = true, squareArt = true, trackUri = tr.uri, meta = if (tr.durationMs > 0) formatTime(tr.durationMs) else null,
                            highlight = false, onLongClick = { a.showDialog(Dialog.AddTo(listOf(tr.uri))) },
                        ) { a.playFrom(l.tracks, i, context) }
                    })
                }
            }
        }
        EntryList(entries)
    }
}

/** One row of a toolbar: its cells (weighted, [fillCell]) share the width and the row's height. */
@Composable
private fun HudToolbar(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CybrTheme.tokens.spacing.m), content = content)
}

/** The export sheet (design 05) over the playlist page: format, paths, options, live preview, share / save. */
@Composable
fun BoxScope.ExportSheet(e: ExportUi, playlists: List<PlaylistView>, lib: Library, a: OniActions, extras: OniExtras) {
    val t = CybrTheme.tokens
    val l = remember(playlists, lib, extras.stats, e.listId) { listSummaries(playlists, lib, extras).firstOrNull { it.id == e.listId } } ?: return
    val o = e.options
    val preview = remember(l, o, extras.rootAbsolute) {
        PlaylistExporter.render(l.name, l.tracks.map { OniViewModel.exportTrack(it) }, o.copy(extended = true), ExportPlace(extras.rootAbsolute, OniViewModel.DEFAULT_DEST))
    }
    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.62f)).hudPress(rememberHudPress(), role = null) { a.closeExport() })
    val land = LocalLandscape.current
    val m3u = o.format != ExportFormat.JSON
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("// EXPORT", style = t.type.header.copy(fontSize = 20.sp), color = t.colors.red)
            Text("  " + l.name.uppercase() + " · " + l.tracks.size + " TRK", style = t.type.data, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            CutButton("Esc", height = 32.dp, contentDescription = "Close export", onClick = a::closeExport)
        }
    }
    val formatBlock: @Composable ColumnScope.() -> Unit = {
        SectionLabel("Format")
        Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            ExportFormat.entries.forEach { f ->
                val sel = o.format == f
                val press = rememberHudPress()
                val look = cutLook(press, true, sel, false)
                Column(
                    Modifier.weight(1f).height(if (land) 60.dp else 76.dp).semantics { contentDescription = "Format " + f.label }
                        .hudPress(press, pulseGlitch = true, onClick = { a.updateExport(o.copy(format = f)) })
                        .cutFrame(10.dp, look.frame, look.fill, look.glow).padding(10.dp),
                ) {
                    Text(f.label, style = t.type.display.copy(fontSize = 22.sp), color = if (sel) t.colors.cyan else t.colors.red)
                    Text(f.blurb, style = t.type.data.copy(fontSize = 8.5.sp, lineHeight = 11.sp), color = t.colors.textMuted)
                }
            }
        }
    }
    val pathsBlock: @Composable ColumnScope.() -> Unit = {
        SectionLabel("Paths")
        Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            PathMode.entries.forEach { m -> CutChip(m.label, o.paths == m, contentDescription = "Paths " + m.label) { a.updateExport(o.copy(paths = m)) } }
        }
        HudCheck("#EXTINF duration + artist - title", o.extinf && m3u, enabled = m3u) { a.updateExport(o.copy(extinf = it)) }
        HudCheck("#PLAYLIST name header", o.header && m3u, enabled = m3u) { a.updateExport(o.copy(header = it)) }
        HudCheck("Embed cover (JSON only)", o.embedArtwork && !m3u, enabled = !m3u) { a.updateExport(o.copy(embedArtwork = it)) }
    }
    val previewBlock: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Preview", Modifier.weight(1f))
            val kb = preview.bytes.size / 1024f
            Text((if (kb < 1) "" + preview.bytes.size + " B" else "%.1f KB".format(kb)) + " · " + preview.lineCount + " LINES" + (if (!m3u && o.embedArtwork) " + ART" else ""), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.textMuted)
        }
        val lines = preview.text.trimEnd('\n').lines().take(8)
        Column(Modifier.fillMaxWidth().cutFrame(6.dp, t.colors.redDeep, t.colors.surface1.copy(alpha = 0.8f)).padding(t.spacing.l)) {
            lines.forEachIndexed { i, line ->
                Row {
                    Text("%-3d".format(i + 1), style = t.type.log, color = t.colors.disabled)
                    Text(line, style = t.type.log, color = if (line.startsWith("#") || line.trimStart().startsWith("\"")) t.colors.cyan else t.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!m3u && o.embedArtwork) Text("    artwork: base64, embedded on save", style = t.type.log, color = t.colors.disabled)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("DEST › ", style = t.type.data.copy(fontSize = 10.sp), color = t.colors.textMuted)
            Text((extrasRoot(extras) + "/" + OniViewModel.DEFAULT_DEST + "/" + preview.fileName), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("PICK ON SAVE", style = t.type.data.copy(fontSize = 10.sp), color = t.colors.red)
        }
    }
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            CutButton("Share", Modifier.weight(1f), height = 48.dp, enabled = !e.busy, contentDescription = "Share export", onClick = a::shareExport)
            CutButton("Save ." + o.format.ext, Modifier.weight(1.6f), filled = true, height = 48.dp, enabled = !e.busy, contentDescription = "Save export", onClick = a::saveExport)
        }
    }
    if (land) {
        // Sideways the sheet fills the window: options left, preview right, Share and Save pinned under both.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxSize()
                .cutFrame(14.dp, t.colors.red, hudPanelColor())
                .hudPress(rememberHudPress(), role = null) { }
                .padding(horizontal = t.spacing.xl, vertical = t.spacing.m)
                .semantics { contentDescription = "Export sheet" },
            verticalArrangement = Arrangement.spacedBy(t.spacing.s),
        ) {
            header()
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(t.spacing.xl)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) { formatBlock(); pathsBlock() }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) { previewBlock() }
            }
            buttons()
        }
    } else {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .cutFrame(14.dp, t.colors.red, hudPanelColor())
                .hudPress(rememberHudPress(), role = null) { }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = t.spacing.xl, vertical = t.spacing.l)
                .semantics { contentDescription = "Export sheet" },
            verticalArrangement = Arrangement.spacedBy(t.spacing.m),
        ) {
            header()
        formatBlock()
        pathsBlock()
        previewBlock()
        buttons()
    }
    }
}

private fun extrasRoot(extras: OniExtras) = extras.rootAbsolute?.substringAfterLast('/')?.ifEmpty { null } ?: "Music"

/** Create flow step 1 (design 04a): name, optional note, cover, seed. */
@Composable
fun CreateNameScreen(ui: AppUi, lib: Library, player: PlayerUi, a: OniActions) {
    val t = CybrTheme.tokens
    val c = ui.create
    Page("New playlist", dock = {}, status = { Text("STEP 01/02", style = t.type.data, color = t.colors.cyan) }) {
        val land = LocalLandscape.current
        val nameBlock: @Composable ColumnScope.() -> Unit = {
            StepTabs(1)
            HudTextField(
                value = c.name, onValueChange = { v -> a.updateCreate { it.copy(name = v.take(40)) } },
                label = "Name", placeholder = "playlist name", modifier = Modifier.fillMaxWidth(),
            )
            Text("%02d/40".format(c.name.length), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.textMuted, modifier = Modifier.align(Alignment.End))
            HudTextField(
                value = c.note, onValueChange = { v -> a.updateCreate { it.copy(note = v.take(200)) } },
                label = "Note · optional", placeholder = "add a note", modifier = Modifier.fillMaxWidth(),
            )
        }
        val coverBlock: @Composable ColumnScope.() -> Unit = {
            SectionLabel("Cover")
            Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                val preview = ListSummary(0, c.name.ifBlank { "new" }, c.selected.mapNotNull { lib.byUri[it] })
                CoverChoice.entries.forEach { choice ->
                    val sel = c.cover == choice
                    val press = rememberHudPress()
                    val look = cutLook(press, true, sel, false)
                    Column(
                        Modifier.weight(1f).semantics { contentDescription = "Cover " + choice.label }
                            .hudPress(press, pulseGlitch = true, onClick = { if (choice == CoverChoice.Image) a.pickCoverImage() else a.updateCreate { it.copy(cover = choice) } })
                            .cutFrame(8.dp, look.frame, look.fill, look.glow).padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val m = Modifier.fillMaxWidth().aspectRatio(1.4f)
                        when (choice) {
                            CoverChoice.Mosaic -> Mosaic(preview.tracks, m)
                            CoverChoice.Glitch -> GlitchCover(c.name.ifBlank { "new" }.hashCode(), m)
                            CoverChoice.Image -> {
                                val bytes = c.coverImage
                                val img = remember(bytes) { bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
                                if (img != null) Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = m.clip(t.shapes.chamfer))
                                else Box(m, contentAlignment = Alignment.Center) { Text("+ IMG", style = t.type.data, color = t.colors.red) }
                            }
                        }
                        Text(choice.label.uppercase(), style = t.type.data.copy(fontSize = 9.sp), color = if (sel) t.colors.cyan else t.colors.textMuted, maxLines = 1)
                    }
                }
            }
        }
        val seedBlock: @Composable ColumnScope.() -> Unit = {
            SectionLabel("Seed from")
            SeedChoice.entries.chunked(if (land) 2 else SeedChoice.entries.size).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                    row.forEach { s ->
                        val label = when (s) {
                            SeedChoice.Queue -> "Queue · " + player.queue.size
                            else -> s.label
                        }
                        CutChip(label, c.seed == s, Modifier.weight(if (land) 1f else chipWeight(label)), contentDescription = "Seed " + s.label) { a.createSeed(s) }
                    }
                }
            }
            if (c.selected.isNotEmpty()) Text("%02d TRACKS PRESELECTED".format(c.selected.size), style = t.type.data.copy(fontSize = 10.sp), color = t.colors.cyan)
        }
        if (land) {
            // Sideways: name and note on the left, the cover and seed choices on the right, so nothing scrolls off.
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = t.spacing.l, vertical = t.spacing.m), horizontalArrangement = Arrangement.spacedBy(t.spacing.xl)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) { nameBlock() }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) { coverBlock(); seedBlock() }
            }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.l, vertical = t.spacing.l), verticalArrangement = Arrangement.spacedBy(t.spacing.l)) {
                nameBlock(); coverBlock(); seedBlock()
            }
        }
        ActionBar {
            CutButton("Back", Modifier.weight(1f), height = 48.dp, onClick = a::back)
            CutButton("Next · add tracks", Modifier.weight(1.8f), filled = true, height = 48.dp, enabled = c.name.isNotBlank(), contentDescription = "Next: add tracks", onClick = a::createNext)
        }
    }
}

@Composable
private fun StepTabs(step: Int) {
    val t = CybrTheme.tokens
    Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
        listOf("01 · Name", "02 · Tracks").forEachIndexed { i, s ->
            val sel = i + 1 == step
            Box(Modifier.weight(1f).height(32.dp).cutFrame(6.dp, if (sel) t.colors.cyan else t.colors.redDeep, if (sel) t.colors.cyanDeep else Color.Transparent), contentAlignment = Alignment.CenterStart) {
                Text(s.uppercase(), style = t.type.data.copy(fontSize = 10.sp), color = if (sel) t.colors.cyan else t.colors.disabled, modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
    }
}

/** The bottom command row of the create flow and the tag editor (in-window, not the nav dock). */
@Composable
fun ActionBar(lead: (@Composable () -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val t = CybrTheme.tokens
    Row(
        Modifier.fillMaxWidth().padding(t.spacing.m).cutFrame(10.dp, t.colors.redDeep, t.colors.scrim.copy(alpha = 0.6f)).padding(t.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.spacing.m),
    ) {
        lead?.invoke()
        content()
    }
}

/** Tracks matching [query] for the add-tracks [filter] (songs by title, albums by album, ...). */
fun addTrackCandidates(lib: Library, query: String, filter: TrackFilter): List<Track> {
    val q = query.trim()
    fun String.hit() = q.isEmpty() || contains(q, ignoreCase = true)
    return when (filter) {
        TrackFilter.Songs -> lib.songs.filter { it.title.hit() || it.artist.hit() }
        TrackFilter.Albums -> lib.albums.filter { it.title.hit() }.flatMap { it.tracks }
        TrackFilter.Artists -> lib.artists.filter { ar -> ar.name.hit() || ar.tracks.any { it.artist.hit() } }.flatMap { it.tracks }
        TrackFilter.Folders -> lib.tracks.filter { it.folder.hit() }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Track::folder).thenBy(String.CASE_INSENSITIVE_ORDER, Track::fileName))
    }
}

/** Create flow step 2 (design 04b): search, filters, check rows, A-Z rail, selection total. */
@Composable
fun CreateTracksScreen(ui: AppUi, lib: Library, a: OniActions) {
    val t = CybrTheme.tokens
    val c = ui.create
    val list = remember(lib, c.query, c.filter) { addTrackCandidates(lib, c.query, c.filter) }
    val selected = remember(c.selected) { c.selected.toSet() }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Page(if (c.targetId != null) "Add tracks" else "Add tracks", dock = {}, status = { Text(if (c.targetId != null) "+ ADD" else "STEP 02/02", style = t.type.data, color = t.colors.cyan) }) {
        val land = LocalLandscape.current
        val header: @Composable (Modifier) -> Unit = { mod ->
        Column(mod.padding(horizontal = t.spacing.l, vertical = t.spacing.m), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Row {
                Text("TARGET › ", style = t.type.data, color = t.colors.textMuted)
                Text(c.name.uppercase(), style = t.type.label, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                HudTextField(value = c.query, onValueChange = { v -> a.updateCreate { it.copy(query = v) } }, label = "Search", placeholder = "title, artist, album", modifier = Modifier.fillMaxWidth())
                Text("" + list.size + " HITS", style = t.type.data.copy(fontSize = 10.sp), color = t.colors.textMuted, modifier = Modifier.align(Alignment.CenterEnd).padding(end = t.spacing.l))
            }
            // The narrow left pane sideways takes the filters two by two so their names stay whole.
            TrackFilter.entries.chunked(if (land) 2 else TrackFilter.entries.size).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                    row.forEach { f -> CutChip(f.label, c.filter == f, Modifier.weight(if (land) 1f else chipWeight(f.label)), contentDescription = "Filter " + f.label) { a.updateCreate { it.copy(filter = f) } } }
                }
            }
        }
        }
        val listRow: @Composable (Modifier) -> Unit = { mod ->
        Row(mod) {
            HudList(list, Modifier.weight(1f).fillMaxHeight(), key = { it.uri }, empty = "NO MATCH", state = state, scrollbar = false) { tr ->
                val on = tr.uri in selected
                HudListRow(
                    tr.title,
                    subtitle = tr.artist.uppercase(),
                    selected = on,
                    subtitleEllipsis = true,
                    leading = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.l)) {
                            CheckMark(on)
                            AlbumArt(tr.uri, Modifier.size(44.dp), maxPx = 96)
                        }
                    },
                    trailing = { if (tr.durationMs > 0) Text(formatTime(tr.durationMs), style = t.type.data, color = t.colors.textMuted) },
                    onClick = { a.updateCreate { cu -> cu.copy(selected = if (on) cu.selected - tr.uri else cu.selected + tr.uri) } },
                )
            }
            val letters = remember(list) { list.map { firstLetter(it, c.filter) }.distinct().toSet() }
            Column(Modifier.width(22.dp).fillMaxHeight().padding(vertical = 4.dp), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                ('A'..'Z').plus('#').forEach { ch ->
                    val has = ch in letters
                    val press = rememberHudPress()
                    Text(
                        ch.toString(), style = t.type.data.copy(fontSize = 9.sp), color = if (has) t.colors.red else t.colors.disabled,
                        modifier = Modifier.hudPress(press, enabled = has) {
                            val i = list.indexOfFirst { firstLetter(it, c.filter) == ch }
                            if (i >= 0) scope.launch { state.scrollToItem(i) }
                        }.semantics { contentDescription = "Jump to $ch" },
                    )
                }
            }
        }
        }
        if (land) {
            // Sideways: the search and filters sit left of the list instead of above it.
            Row(Modifier.fillMaxWidth().weight(1f)) {
                header(Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState()))
                listRow(Modifier.weight(0.58f).fillMaxHeight())
            }
        } else {
            header(Modifier.fillMaxWidth())
            listRow(Modifier.fillMaxWidth().weight(1f))
        }
        val picked = c.selected.mapNotNull { lib.byUri[it] }
        ActionBar(lead = {
            Column {
                Text("%02d".format(picked.size), style = t.type.display.copy(fontSize = 24.sp), color = t.colors.cyan)
                Text("SEL · +" + formatTime(picked.sumOf { it.durationMs }), style = t.type.data.copy(fontSize = 9.sp), color = t.colors.textMuted)
            }
        }) {
            Spacer(Modifier.weight(0.2f))
            CutButton("< Back", height = 48.dp, onClick = a::back)
            CutButton(
                (if (c.targetId != null) "Add %02d" else "Save %02d").format(picked.size), Modifier.weight(1f), filled = true, height = 48.dp,
                enabled = c.targetId == null || picked.isNotEmpty(), contentDescription = "Save playlist", onClick = a::createSave,
            )
        }
    }
}

private fun firstLetter(t: Track, f: TrackFilter): Char {
    val s = when (f) {
        TrackFilter.Songs -> t.title
        TrackFilter.Albums -> t.album
        TrackFilter.Artists -> t.artist
        TrackFilter.Folders -> t.folder.ifEmpty { t.fileName }
    }
    val c = s.trim().firstOrNull()?.uppercaseChar() ?: '#'
    return if (c in 'A'..'Z') c else '#'
}

@Composable
private fun CheckMark(on: Boolean) {
    val t = CybrTheme.tokens
    Box(Modifier.size(20.dp).drawBehind {
        val b = 1.dp.toPx()
        if (on) {
            drawRect(t.colors.cyan)
            val p = Path().apply { moveTo(size.width * 0.22f, size.height * 0.52f); lineTo(size.width * 0.42f, size.height * 0.72f); lineTo(size.width * 0.8f, size.height * 0.3f) }
            drawPath(p, t.colors.bg, style = Stroke(2.4.dp.toPx()))
        } else drawRect(t.colors.redDim, Offset(b / 2, b / 2), Size(size.width - b, size.height - b), style = Stroke(b))
    })
}

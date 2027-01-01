package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.HudHeader
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.HudWindowButton
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Album
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Track

@Composable
fun Header(title: String, status: @Composable RowScope.() -> Unit = {}) {
    val t = CybrTheme.tokens
    HudHeader(
        title = { Text("// ${title.uppercase()}", style = t.type.header, color = t.colors.red, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        status = { Row(horizontalArrangement = Arrangement.spacedBy(t.spacing.s), verticalAlignment = Alignment.CenterVertically) { status() } },
    )
}

/** One entry of a mixed list (headings, folders and tracks in one `HudList`). */
class ListEntry(val key: Any, val content: @Composable () -> Unit)

/** A scrolling separator list of [entries] (layout v2: no boxes, full-width thin lines). */
@Composable
fun EntryList(entries: List<ListEntry>, modifier: Modifier = Modifier, scrollKey: String? = null) {
    val state = if (scrollKey != null) keptListState(scrollKey) else rememberLazyListState()
    HudList(entries, modifier.fillMaxSize(), key = { it.key }, state = state, scrollbar = true) { it.content() }
}

fun trackEntries(list: List<Track>, a: OniActions, numbered: Boolean = false, keyPrefix: String = ""): List<ListEntry> =
    list.mapIndexed { i, tr ->
        ListEntry(keyPrefix + tr.uri) {
            TrackRow(tr, onClick = { a.play(list, i) }, onLongClick = { a.showDialog(Dialog.AddTo(listOf(tr.uri))) }, showArt = !numbered, number = numbered)
        }
    }

@Composable
private fun ListHeading(text: String) {
    SectionLabel(text, Modifier.padding(horizontal = CybrTheme.tokens.spacing.gutter))
}

/** Tracks the main dock's Play button plays for the current tab. */
private fun playableFor(ui: AppUi, lib: Library): List<Track> = when (ui.tab) {
    Tab.Folders -> lib.folder(ui.folderPath).tracks
    else -> lib.songs
}

@Composable
fun BrowseScreen(ui: AppUi, lib: Library, hasRoot: Boolean, a: OniActions) {
    val t = CybrTheme.tokens
    val playable = remember(ui.tab, ui.folderPath, lib) { playableFor(ui, lib) }
    val land = LocalLandscape.current
    Page("Library", tabs = if (land) null else ({ MainTabs(ui, a) }), mini = true, dock = {}, status = {
        Text(lib.tracks.size.toString() + " TRK", style = t.type.data.copy(fontSize = 9.5.sp), color = t.colors.cyan, maxLines = 1)
    }) {
        // Play (the list on screen, from the top) and Search: the old main dock's commands, in-window.
        // Sideways the tabs and the two commands share one row, so the list gets the height.
        val commands: @Composable () -> Unit = {
            CutButton("> Play", filled = true, height = 36.dp, minWidth = if (land) 80.dp else 96.dp, enabled = playable.isNotEmpty(), contentDescription = "Play") { a.play(playable, 0) }
            CutButton("Search", height = 36.dp, minWidth = if (land) 80.dp else 96.dp) { a.open(Screen.Search) }
        }
        if (land) Row(Modifier.fillMaxWidth().padding(vertical = t.spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { MainTabs(ui, a) }
            Row(Modifier.padding(end = t.spacing.gutter), horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) { commands() }
        } else Row(Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.s), horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) { commands() }
        if (ui.scanning) Text(ui.scanStatus ?: "SCANNING", style = t.type.data, color = t.colors.cyan, modifier = Modifier.padding(horizontal = t.spacing.gutter))
        when {
            !hasRoot -> FirstRun(a)
            lib.tracks.isEmpty() -> HudEmptyState(if (ui.scanning) "SCANNING" else "NO AUDIO FOUND  //  SETTINGS > RESCAN", Modifier.fillMaxSize())
            else -> when (ui.tab) {
                Tab.Artists -> HudList(lib.artists, Modifier.fillMaxSize(), key = { it.name }, state = keptListState("artists"), scrollbar = true) { artist ->
                    OniRow(
                        artist.name,
                        "${artist.albums.size} ALB  /  ${artist.tracks.size} TRK",
                        artUri = artist.albums.first().artUri,
                        showArt = true,
                    ) { a.open(Screen.ArtistScreen(artist.name)) }
                }
                Tab.Albums -> HudList(lib.albums, Modifier.fillMaxSize(), key = { it.key }, state = keptListState("albums"), scrollbar = true) { album -> AlbumRow(album) { a.open(Screen.AlbumScreen(album.key)) } }
                Tab.Songs -> EntryList(remember(lib, a) { trackEntries(lib.songs, a) }, scrollKey = "songs")
                Tab.Folders -> FolderPane(ui.folderPath, lib, a)
            }
        }
    }
}

@Composable
private fun FirstRun(a: OniActions) {
    val t = CybrTheme.tokens
    Column(
        Modifier.fillMaxSize().padding(t.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(t.spacing.l, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("NO MUSIC FOLDER", style = t.type.section, color = t.colors.red)
        Text("Pick the folder that holds your music. OniPlayer reads only that folder.", style = t.type.body, color = t.colors.textMuted)
        HudWindowButton("Pick folder", onClick = a::pickFolder)
    }
}

@Composable
fun AlbumRow(album: Album, onClick: () -> Unit) {
    OniRow(album.title, "${album.artist}  /  ${album.tracks.size} TRK", artUri = album.artUri, showArt = true, onClick = onClick)
}

@Composable
private fun FolderPane(path: String, lib: Library, a: OniActions) {
    val t = CybrTheme.tokens
    val view = remember(lib, path) { lib.folder(path) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.spacing.m),
        ) {
            Text("/" + path, style = t.type.data, color = t.colors.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (path.isNotEmpty()) HudWindowButton("Up", contentDescription = "Parent folder", onClick = { a.openFolder(path.substringBeforeLast('/', "")) })
        }
        val entries = remember(view, path) {
            view.folders.map { name ->
                ListEntry("d:$name") { OniRow("$name/", "FOLDER", meta = ">") { a.openFolder(if (path.isEmpty()) name else "$path/$name") } }
            } + trackEntries(view.tracks, a, keyPrefix = "f:")
        }
        EntryList(entries, scrollKey = "folder:$path")
    }
}

@Composable
fun ArtistDetail(name: String, lib: Library, a: OniActions) {
    val artist = lib.artist(name)
    val green = CybrTheme.tokens.colors.green
    Page(
        name,
        mini = true,
        dock = { BackDock(a, primary = artist?.let { ar -> HudDockAction("Play", green, { a.play(ar.tracks, 0) }) }) },
    ) {
        if (artist == null) {
            HudEmptyState("ARTIST GONE", Modifier.fillMaxSize()); return@Page
        }
        HudList(artist.albums, Modifier.fillMaxSize(), key = { it.key }, scrollbar = true) { album -> AlbumRow(album) { a.open(Screen.AlbumScreen(album.key)) } }
    }
}

@Composable
fun AlbumDetail(key: String, lib: Library, a: OniActions) {
    val t = CybrTheme.tokens
    val album = lib.album(key)
    Page(
        album?.title ?: "Album",
        mini = true,
        dock = {
            BackDock(
                a,
                primary = album?.let { al -> HudDockAction("Play", t.colors.green, { a.play(al.tracks, 0) }) },
                secondary = album?.let { al ->
                    HudDockAction("Add", t.colors.cyan, { a.showDialog(Dialog.AddTo(al.tracks.map { it.uri })) }, contentDescription = "Add album to playlist")
                },
            )
        },
    ) {
        if (album == null) {
            HudEmptyState("ALBUM GONE", Modifier.fillMaxSize()); return@Page
        }
        val entries = remember(album) {
            buildList {
                add(
                    ListEntry("head") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.m),
                            horizontalArrangement = Arrangement.spacedBy(t.spacing.l),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AlbumArt(album.artUri, Modifier.size(112.dp), maxPx = 384)
                            Column(verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                                Text(album.artist, style = t.type.title, color = t.colors.text)
                                val total = album.tracks.sumOf { it.durationMs }
                                Text("${album.tracks.size} TRK  /  ${formatTime(total)}", style = t.type.data, color = t.colors.cyan)
                            }
                        }
                    },
                )
                var disc = -1
                val multiDisc = album.tracks.any { it.discNo > 1 }
                album.tracks.forEachIndexed { i, tr ->
                    val d = tr.discNo.coerceAtLeast(1)
                    if (multiDisc && d != disc) {
                        disc = d
                        add(ListEntry("disc$d") { ListHeading("Disc $d") })
                    }
                    add(
                        ListEntry(tr.uri) {
                            TrackRow(tr, onClick = { a.play(album.tracks, i) }, onLongClick = { a.showDialog(Dialog.AddTo(listOf(tr.uri))) }, showArt = false, number = true)
                        },
                    )
                }
            }
        }
        EntryList(entries)
    }
}

@Composable
fun SearchScreen(query: String, lib: Library, a: OniActions) {
    val t = CybrTheme.tokens
    val results = remember(lib, query) { lib.search(query) }
    Page("Search", mini = true, dock = { BackDock(a) }) {
        HudTextField(
            value = query,
            onValueChange = a::setQuery,
            label = "Title, artist, album, genre, year, composer",
            placeholder = "type to search",
            modifier = Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.s),
        )
        if (query.isNotBlank() && results.isEmpty) {
            HudEmptyState("NO MATCH", Modifier.fillMaxSize()); return@Page
        }
        val directSongs = remember(results) {
            results.songHits.filter { hit ->
                hit.matchedBy.any {
                    it == com.oni3xe.oniplayer.data.SearchMatchField.Title ||
                        it == com.oni3xe.oniplayer.data.SearchMatchField.Artist ||
                        it == com.oni3xe.oniplayer.data.SearchMatchField.Album
                }
            }.map { it.track }
        }
        val entries = remember(results, directSongs) {
            buildList {
                if (results.artists.isNotEmpty()) {
                    add(ListEntry("h-art") { ListHeading("Artists ${results.artists.size}") })
                    results.artists.forEach { artist ->
                        add(
                            ListEntry("a:" + artist.name) {
                                OniRow(artist.name, "${artist.tracks.size} TRK", artUri = artist.albums.first().artUri, showArt = true) { a.open(Screen.ArtistScreen(artist.name)) }
                            },
                        )
                    }
                }
                if (results.albums.isNotEmpty()) {
                    add(ListEntry("h-alb") { ListHeading("Albums ${results.albums.size}") })
                    results.albums.forEach { album -> add(ListEntry("b:" + album.key) { AlbumRow(album) { a.open(Screen.AlbumScreen(album.key)) } }) }
                }
                if (directSongs.isNotEmpty()) {
                    add(ListEntry("h-song") { ListHeading("Songs ${directSongs.size}") })
                    addAll(trackEntries(directSongs, a, keyPrefix = "s:"))
                }
                results.tagGroups.forEach { group ->
                    val tag = group.field.label
                    add(ListEntry("h-tag:" + group.field.name) { ListHeading("$tag ${group.tracks.size}") })
                    group.tracks.forEachIndexed { idx, track ->
                        val tagVal = when (group.field) {
                            com.oni3xe.oniplayer.data.SearchMatchField.Genre -> track.genre
                            com.oni3xe.oniplayer.data.SearchMatchField.AlbumArtist -> track.albumArtist
                            com.oni3xe.oniplayer.data.SearchMatchField.Year -> track.year
                            com.oni3xe.oniplayer.data.SearchMatchField.Composer -> track.composer
                            else -> ""
                        }
                        val sub = "$tag · $tagVal · ${track.artist}"
                        add(
                            ListEntry("tag:" + group.field.name + ":" + track.uri) {
                                OniRow(track.title, sub, artUri = track.uri, showArt = true) {
                                    a.play(group.tracks, idx)
                                    a.open(Screen.NowPlaying)
                                }
                            },
                        )
                    }
                }
            }
        }
        EntryList(entries)
    }
}

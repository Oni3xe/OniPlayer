package com.oni3xe.oniplayer.ui

import androidx.compose.runtime.LongState
import androidx.compose.runtime.staticCompositionLocalOf
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.data.TrackStats
import com.oni3xe.oniplayer.export.ExportOptions
import com.oni3xe.oniplayer.tags.ArtworkChange
import com.oni3xe.oniplayer.tags.TagEdits
import com.oni3xe.oniplayer.tags.TagFields

enum class Tab(val short: String, val full: String) { Artists("Art", "Artists"), Albums("Alb", "Albums"), Songs("Song", "Songs"), Folders("Dir", "Folders") }

sealed interface Screen {
    data object Browse : Screen
    data class ArtistScreen(val name: String) : Screen
    data class AlbumScreen(val key: String) : Screen
    data object Search : Screen
    data object Playlists : Screen
    /** A playlist; negative ids are the smart lists ([com.oni3xe.oniplayer.data.SmartList]). */
    data class PlaylistScreen(val id: Long) : Screen
    /** New playlist, step 1 (name, note, cover, seed) and step 2 (add tracks). State is [AppUi.create]. */
    data object CreateName : Screen
    data object CreateTracks : Screen
    /** Tag editor for one file. State is [AppUi.editor]. */
    data class TagEditor(val uri: String) : Screen
    /** Square crop of a picked playlist image. */
    data class CropCover(val playlistId: Long, val uri: String) : Screen
    data object NowPlaying : Screen
    data object Queue : Screen
    data object Eq : Screen
    /** The Settings tab (far right of the browse tabs). Theme lives here. */
    data object Settings : Screen

    /** Browse-type screens keep the mini player pinned at the bottom. */
    val showsMini: Boolean get() = this !is CropCover && this !is NowPlaying && this !is Queue && this !is Eq && this !is Settings &&
        this !is CreateName && this !is CreateTracks && this !is TagEditor
}

sealed interface Dialog {
    data class AddTo(val uris: List<String>) : Dialog
    data class NewPlaylist(val uris: List<String>) : Dialog
    data class Rename(val id: Long, val name: String) : Dialog
    data class ConfirmDelete(val id: Long, val name: String) : Dialog
    /** Leaving the tag editor or the create flow with unsaved input. */
    data object DiscardEdits : Dialog
    /** System Back on the home pane: leave the app? */
    data object ExitConfirm : Dialog
    /** Short status line ("TAGS WRITTEN", "!! WRITE FAILED: ..."). */
    data class Notice(val text: String) : Dialog
    /** Playlist import summary and review. Unresolved imports are saved only when the user confirms. */
    data class ImportResult(
        val name: String,
        val entries: List<com.oni3xe.oniplayer.export.ImportEntry>,
        val decisions: List<com.oni3xe.oniplayer.export.ImportDecision>,
        val library: List<Track>,
        val saved: Boolean = false,
        val session: String = java.util.UUID.randomUUID().toString(),
    ) : Dialog
    /** Long-press on a playlist: Edit, Rename, Delete, Add to another playlist. */
    data class PlaylistMenu(val id: Long, val name: String) : Dialog
    /** Picker of the other playlists that receive this playlist's tracks. */
    data class AppendTo(val id: Long) : Dialog
    data class CropCover(val id: Long, val uri: String) : Dialog
}

/** Playlists page filter and sort. */
enum class ListFilter(val label: String) { All("All"), Mine("Mine"), Smart("Smart"), Pinned("Pinned") }
enum class ListSort(val label: String) { Recent("Recent"), Name("Name") }

/** What the queue was started from ("NIGHT DRIVE"): drives the LIVE badge and the Now Playing header. */
data class PlayContext(val label: String, val listId: Long? = null)

enum class CoverChoice(val label: String) { Mosaic("Auto mosaic"), Glitch("Glitch gen"), Image("Pick image") }
enum class SeedChoice(val label: String) { Empty("Empty"), Queue("Queue"), Album("Album"), Search("Search") }
enum class TrackFilter(val label: String) { Songs("Songs"), Albums("Albums"), Artists("Artists"), Folders("Folders") }

/** The two-step create flow. [selected] keeps tap order. */
data class CreateUi(
    val name: String = "",
    val note: String = "",
    val cover: CoverChoice = CoverChoice.Mosaic,
    val coverImage: ByteArray? = null,
    val seed: SeedChoice = SeedChoice.Empty,
    val query: String = "",
    val filter: TrackFilter = TrackFilter.Songs,
    val selected: List<String> = emptyList(),
    /** Set when step 2 adds to an existing playlist (playlist detail [ + ADD ]) instead of creating one. */
    val targetId: Long? = null,
) {
    val dirty: Boolean get() = name.isNotBlank() || note.isNotBlank() || selected.isNotEmpty()
}

/** Artwork shown in the editor: what the file has, or the pending change. */
data class EditorArt(val bytes: ByteArray?, val mime: String?, val change: ArtworkChange = ArtworkChange.Keep, val source: String = "EMBEDDED")

data class EditorUi(
    val uri: String,
    val loading: Boolean = true,
    val original: TagFields = TagFields(),
    val edited: TagFields = TagFields(),
    val art: EditorArt = EditorArt(null, null),
    val tagKind: String = "",
    val format: String = "",
    val keepBackup: Boolean = true,
    val applyAlbum: Boolean = false,
    val albumTracks: Int = 1,
    val hasBackup: Boolean = false,
    val writing: Boolean = false,
    val error: String? = null,
) {
    val changes get() = TagEdits.diff(original, edited)
    val dirty: Boolean get() = changes.isNotEmpty() || art.change != ArtworkChange.Keep
    val invalid get() = TagEdits.invalid(edited)
}

/** Export sheet over a playlist. */
data class ExportUi(val listId: Long, val options: ExportOptions = ExportOptions(), val busy: Boolean = false)

/** The Now Playing spectrum: live levels, or null for the styled fallback. [prompt] shows the mic rationale chip. */
data class VisualUi(
    /** A fixed frame (previews and screenshots); live sessions leave it null and use [levelsNow]. */
    val levels: FloatArray? = null,
    /**
     * The live band levels, read lazily. Only draw lambdas may call it: it reads snapshot state, so a frame
     * redraws the visualizer and never recomposes the screen. Keep the lambda stable (remember it).
     */
    val levelsNow: (() -> FloatArray?)? = null,
    val live: Boolean = false,
    val prompt: Boolean = false,
    val denied: Boolean = false,
    /** Picked visualizer style (persisted). */
    val style: VizStyle = VizStyle.Spectrum,
    /** True while the RECORD_AUDIO explanation is shown. */
    val explain: Boolean = false,
    val granted: Boolean = false,
) {
    /** The current frame: the live feed when there is one, else the fixed [levels]. */
    fun latest(): FloatArray? = levelsNow?.invoke() ?: levels
}

/** Everything beyond the v1 state that the redesigned screens read; defaults keep tests and previews short. */
data class OniExtras(
    val stats: Map<String, TrackStats> = emptyMap(),
    val visual: VisualUi = VisualUi(),
    /** Pins the simulated spectrum / animations to one frame (screenshots). */
    val frameMs: Long? = null,
    /** Epoch ms used for "EDIT 2D" ages (screenshots pin it). */
    val now: Long = System.currentTimeMillis(),
    /** The music root as a device path ("/storage/emulated/0/Music"), for absolute export paths. */
    val rootAbsolute: String? = null,
    /** Folder holding picked playlist covers (covers/<id>); null in tests. */
    val coverDir: String? = null,
)

data class AppUi(
    val stack: List<Screen> = listOf(Screen.Browse),
    val tab: Tab = Tab.Artists,
    val folderPath: String = "",
    val query: String = "",
    val rootLabel: String? = null,
    val scanning: Boolean = false,
    val scanStatus: String? = null,
    val dialog: Dialog? = null,
    val listFilter: ListFilter = ListFilter.All,
    val listSort: ListSort = ListSort.Recent,
    val playContext: PlayContext? = null,
    val create: CreateUi = CreateUi(),
    val editor: EditorUi? = null,
    val export: ExportUi? = null,
    /** Playlist id to open in edit mode (set by the long-press sheet's Edit). */
    val editPlaylistId: Long? = null,
) {
    val screen: Screen get() = stack.last()
}

data class PlaylistView(val playlist: Playlist, val items: List<PlaylistItem>)

data class QueueEntry(val uri: String, val title: String, val artist: String)

data class PlayerUi(
    val current: Track? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
) {
    val hasItem: Boolean get() = uri != null
}

/**
 * Playback position as snapshot state. It ticks twice a second, so only the seek bar and the deck bar read it
 * (in their own scope or a draw lambda); the screens never do. Null (tests, previews) falls back to [PlayerUi.positionMs].
 */
val LocalPlaybackPosition = staticCompositionLocalOf<LongState?> { null }

/** Every UI action. Defaults are no-ops so previews and screenshot tests can pass `object : OniActions {}`. */
interface OniActions {
    fun setTab(tab: Tab) {}
    fun open(screen: Screen) {}
    /** Command Strip: tap a segment, swipe the pager, tap or swipe up the deck bar. */
    fun selectPane(pane: Pane) {}
    fun back() {}
    /** Leaves the app (the exit prompt's Exit). */
    fun exitApp() {}
    fun openFolder(path: String) {}
    fun setQuery(q: String) {}
    fun play(list: List<Track>, index: Int) {}
    fun togglePlay() {}
    fun next() {}
    fun previous() {}
    fun seekTo(ms: Long) {}
    fun toggleShuffle() {}
    fun cycleRepeat() {}
    fun playQueueAt(index: Int) {}
    fun moveQueue(from: Int, to: Int) {}
    fun removeQueue(index: Int) {}
    fun clearQueue() {}
    fun pickFolder() {}
    fun rescan() {}
    fun showDialog(dialog: Dialog?) {}
    fun addToPlaylist(id: Long, uris: List<String>) {}
    fun newPlaylist(name: String, uris: List<String>) {}
    fun renamePlaylist(id: Long, name: String) {}
    fun deletePlaylist(id: Long) {}
    fun movePlaylistItem(playlistId: Long, from: Int, to: Int) {}
    fun removePlaylistItem(playlistId: Long, itemId: Long) {}
    fun eqEnabled(on: Boolean) {}
    fun replayGainEnabled(on: Boolean) {}
    fun eqPreset(index: Int) {}
    fun eqBand(band: Int, level: Int) {}
    fun eqCurveBand(band: Int, db: Float) {}
    fun eqSelectPreset(name: String) {}
    fun eqSelectCustom(name: String) {}
    /** Saves the curve as a new custom EQ; returns an error line or null. */
    fun eqSaveCustom(name: String): String? = null
    fun eqRenameCustom(old: String, name: String): String? = null
    fun eqDeleteCustom(name: String) {}
    fun eqUpdateCustom() {}
    /** Long-press sheet > Edit: opens the playlist in edit mode. */
    fun editPlaylist(id: Long) {}
    fun appendPlaylistTo(from: Long, to: Long) {}
    /** Edit mode image control: opens the system photo picker. */
    fun pickPlaylistImage(id: Long) {}
    fun playlistImagePicked(id: Long, uri: String) {}
    /** Saves the square crop ([crop] in source pixels: left, top, size). */
    fun savePlaylistImage(id: Long, uri: String, left: Float, top: Float, size: Float) {}
    fun resetPlaylistImage(id: Long) {}
    fun cancelCrop() {}

    // Redesign (v1 design): defaults are no-ops like the rest.
    /** Plays [list] from [index] and remembers where it came from ([PlayContext]). */
    fun playFrom(list: List<Track>, index: Int, context: PlayContext?) = play(list, index)
    fun toggleFavourite(uri: String) {}
    fun requestVisualizer() {}
    fun setVizStyle(style: VizStyle) {}
    /** Tap on the visualizer: opens the picker; first time on a reactive style it starts the permission explanation. */
    fun vizReactiveTap() {}
    fun vizExplainAccepted() {}
    fun vizExplainDismissed() {}
    /** Manual retry of RECORD_AUDIO from the picker, allowed after a denial. */
    fun vizRetryPermission() {}
    fun dismissVisualizerPrompt() {}
    fun setListFilter(filter: ListFilter) {}
    fun setListSort(sort: ListSort) {}
    fun togglePin(id: Long) {}
    fun importPlaylist() {}
    fun finishPlaylistImport(name: String, uris: List<String>) {}
    fun startCreate(seedUris: List<String> = emptyList()) {}
    fun startAddTo(listId: Long) {}
    fun updateCreate(change: (CreateUi) -> CreateUi) {}
    fun createSeed(seed: SeedChoice) {}
    fun pickCoverImage() {}
    fun createNext() {}
    fun createSave() {}
    fun openExport(listId: Long) {}
    fun updateExport(options: ExportOptions) {}
    fun closeExport() {}
    fun saveExport() {}
    fun shareExport() {}
    fun openTags(uri: String) {}
    fun editTag(field: com.oni3xe.oniplayer.tags.TagField, value: String) {}
    fun editorOption(keepBackup: Boolean? = null, applyAlbum: Boolean? = null) {}
    fun replaceArtFromFile() {}
    fun useFolderArt() {}
    fun removeArt() {}
    fun writeTags() {}
    fun revertTags() {}
    fun discardAndLeave() {}
}

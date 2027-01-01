package com.oni3xe.oniplayer.ui

import android.app.Application
import android.content.Intent
import android.content.IntentSender
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.EqCurve
import com.oni3xe.oniplayer.data.PlaylistImages
import com.oni3xe.oniplayer.data.Prefs
import com.oni3xe.oniplayer.data.ScanLog
import com.oni3xe.oniplayer.data.Scanner
import com.oni3xe.oniplayer.data.SmartList
import com.oni3xe.oniplayer.data.SmartPlaylists
import com.oni3xe.oniplayer.data.Track
import com.oni3xe.oniplayer.data.TrackStats
import com.oni3xe.oniplayer.export.ExportArt
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.export.ExportOptions
import com.oni3xe.oniplayer.export.ExportPlace
import com.oni3xe.oniplayer.export.ExportTrack
import com.oni3xe.oniplayer.export.PlaylistExporter
import com.oni3xe.oniplayer.export.SafPaths
import com.oni3xe.oniplayer.playback.EqEngine
import com.oni3xe.oniplayer.playback.toMediaItem
import com.oni3xe.oniplayer.tags.ArtworkChange
import com.oni3xe.oniplayer.tags.TagEdits
import com.oni3xe.oniplayer.tags.TagField
import com.oni3xe.oniplayer.tags.TagFields
import com.oni3xe.oniplayer.tags.TagRepository
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Things only the activity can do (system pickers, permission and consent prompts, share sheet). */
sealed interface UiRequest {
    data object MicPermission : UiRequest
    data class SaveExport(val fileName: String, val format: ExportFormat) : UiRequest
    data class Share(val uri: Uri, val mime: String) : UiRequest
    data class PickImage(val forCover: Boolean) : UiRequest
    data class PickPlaylistImage(val id: Long) : UiRequest
    data object PickPlaylistFile : UiRequest
    data class WriteConsent(val sender: IntentSender) : UiRequest
}

class OniViewModel(app: Application) : AndroidViewModel(app), OniActions {
    private val db = OniDb.get(app)
    private val prefs = Prefs(app)
    private val scanner = Scanner(app, db)
    private val tags = TagRepository(app, db)
    var controller: MediaController? = null

    private val _ui = MutableStateFlow(AppUi(rootLabel = prefs.rootUri?.let { label(Uri.parse(it)) }))
    val ui: StateFlow<AppUi> = _ui

    private val requestChannel = Channel<UiRequest>(Channel.BUFFERED)
    val requests: Flow<UiRequest> = requestChannel.receiveAsFlow()

    /** A failed read of a table (it should not happen now that reads are snapshots) is retried, not a crash. */
    private fun <T> Flow<T>.resilient(): Flow<T> = retry(3) { e -> ScanLog.info("observe retry: " + e.javaClass.simpleName); delay(250); true }

    val library: StateFlow<Library> = db.tracks().observe().resilient().map { Library(it) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, Library(emptyList()))

    val playlists: StateFlow<List<PlaylistView>> = combine(db.playlists().observe().resilient(), db.playlists().observeItems().resilient()) { lists, items ->
        val byList = items.groupBy { it.playlistId }
        lists.map { PlaylistView(it, byList[it.id].orEmpty()) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val stats: StateFlow<Map<String, TrackStats>> = db.stats().observe().resilient().map { list -> list.associateBy { it.uri } }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val hasRoot: Boolean get() = prefs.rootUri != null

    /** The music root as a device path, when the provider is local storage. */
    val rootAbsolute: String? get() = prefs.rootUri?.let { runCatching { SafPaths.absolute(DocumentsContract.getTreeDocumentId(Uri.parse(it))) }.getOrNull() }

    var vizPromptDismissed: Boolean
        get() = prefs.raw.getBoolean("viz_prompt_dismissed", false)
        set(v) = prefs.raw.edit().putBoolean("viz_prompt_dismissed", v).apply()

    private fun request(r: UiRequest) { requestChannel.trySend(r) }
    private fun notice(text: String) = _ui.update { it.copy(dialog = Dialog.Notice(text)) }

    /** A page tab: selects [tab] and leaves the Settings tab (Settings and page tabs are one tab row). */
    override fun setTab(tab: Tab) = _ui.update { s -> s.copy(tab = tab, stack = s.stack.filterNot { it == Screen.Settings }.ifEmpty { listOf(Screen.Browse) }) }
    override fun open(screen: Screen) {
        // Pane roots go through the strip rules (flat panes); Settings and detail pages push.
        val pane = Nav.paneOf(screen)
        if (pane != null && screen != Screen.Settings) selectPane(pane)
        else _ui.update { if (it.screen == screen) it else it.copy(stack = it.stack + screen) }
    }

    override fun selectPane(pane: Pane) = _ui.update { s ->
        if (s.export != null || s.dialog != null) s else s.copy(stack = Nav.select(s.stack, pane))
    }

    /** Back: see [afterBack] (dialog, export sheet, unsaved-edit guards, pop, home pane, exit prompt). */
    override fun back() = _ui.update { it.afterBack(hasPlayback = (controller?.mediaItemCount ?: 0) > 0) }

    private fun pop() = _ui.update { it.popped() }

    override fun discardAndLeave() {
        _ui.update { it.copy(dialog = null) }
        pop()
    }

    override fun openFolder(path: String) = _ui.update { it.copy(folderPath = path) }
    override fun setQuery(q: String) = _ui.update { it.copy(query = q) }
    override fun showDialog(dialog: Dialog?) = _ui.update { it.copy(dialog = dialog) }

    /** Plays [index] and queues the rest of that list (the whole list, starting at the tapped track). */
    override fun play(list: List<Track>, index: Int) {
        val c = controller ?: return
        if (list.isEmpty()) return
        c.setMediaItems(list.map { it.toMediaItem() }, index.coerceIn(0, list.lastIndex), 0)
        c.prepare()
        c.play()
        _ui.update { it.copy(playContext = null) }
    }

    override fun playFrom(list: List<Track>, index: Int, context: PlayContext?) {
        play(list, index)
        if (controller != null && list.isNotEmpty()) _ui.update { it.copy(playContext = context) }
    }

    override fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    override fun next() { controller?.seekToNext() }
    override fun previous() { controller?.seekToPrevious() }
    override fun seekTo(ms: Long) { controller?.seekTo(ms) }
    override fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    override fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }
    override fun playQueueAt(index: Int) { controller?.run { seekToDefaultPosition(index); prepare(); play() } }
    override fun moveQueue(from: Int, to: Int) { controller?.moveMediaItem(from, to) }
    override fun removeQueue(index: Int) { controller?.removeMediaItem(index) }
    override fun clearQueue() { controller?.run { stop(); clearMediaItems() } }

    /** Called with the tree the user picked (persisted permission already taken). */
    fun setRoot(tree: Uri) {
        val app = getApplication<Application>()
        val old = prefs.rootUri
        if (old != null && old != tree.toString()) {
            runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        prefs.rootUri = tree.toString()
        _ui.update { it.copy(rootLabel = label(tree), folderPath = "") }
        rescan()
    }

    override fun rescan() {
        val root = prefs.rootUri ?: return
        if (_ui.value.scanning) return
        _ui.update { it.copy(scanning = true, scanStatus = "SCANNING") }
        viewModelScope.launch {
            val status = runCatching {
                scanner.scan(Uri.parse(root)) { s -> _ui.update { it.copy(scanStatus = s) } }
            }.fold(
                { "" + it.total + " FILES  +" + it.added + "  ~" + it.updated + "  -" + it.removed + (if (it.moved + it.merged > 0) "  >" + (it.moved + it.merged) else "") },
                { "SCAN FAILED: " + it.javaClass.simpleName },
            )
            _ui.update { it.copy(scanning = false, scanStatus = status) }
        }
    }

    override fun addToPlaylist(id: Long, uris: List<String>) {
        viewModelScope.launch { db.playlists().add(id, uris) }
        showDialog(null)
    }

    override fun newPlaylist(name: String, uris: List<String>) {
        val n = name.trim().ifEmpty { return }
        viewModelScope.launch {
            val id = db.playlists().insert(Playlist(name = n, editedAt = System.currentTimeMillis()))
            if (uris.isNotEmpty()) db.playlists().add(id, uris)
        }
        showDialog(null)
    }

    override fun editPlaylist(id: Long) {
        showDialog(null)
        _ui.update { it.copy(editPlaylistId = id) }
        open(Screen.PlaylistScreen(id))
    }

    /** Appends this playlist's tracks to [to], skipping tracks the target already has (no duplicates). */
    override fun appendPlaylistTo(from: Long, to: Long) {
        viewModelScope.launch {
            val lists = playlists.value
            val src = lists.firstOrNull { it.playlist.id == from }?.items?.sortedBy { it.position }?.map { it.trackUri }.orEmpty()
            val have = lists.firstOrNull { it.playlist.id == to }?.items?.map { it.trackUri }?.toSet().orEmpty()
            val add = src.distinct().filter { it !in have }
            if (add.isNotEmpty()) db.playlists().add(to, add)
            notice(if (add.isEmpty()) "NOTHING TO ADD  //  ALREADY IN THAT PLAYLIST" else "ADDED " + add.size + " TRACKS")
        }
    }

    override fun pickPlaylistImage(id: Long) = request(UiRequest.PickPlaylistImage(id))

    override fun playlistImagePicked(id: Long, uri: String) {
        showDialog(null)
        open(Screen.CropCover(id, uri))
    }

    override fun cancelCrop() = back()

    override fun savePlaylistImage(id: Long, uri: String, left: Float, top: Float, size: Float) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching { PlaylistImages.saveCrop(app, id, Uri.parse(uri), left, top, size) }.getOrNull()
            }
            if (path == null) { notice("!! IMAGE UNREADABLE"); return@launch }
            val old = db.playlists().byId(id)?.coverPath
            db.playlists().setCover(id, Playlist.COVER_IMAGE, path)
            if (!old.isNullOrEmpty() && old != path) withContext(Dispatchers.IO) { File(old).delete() }
            _ui.update { s -> s.copy(stack = s.stack.filterNot { it is Screen.CropCover }) }
        }
    }

    override fun resetPlaylistImage(id: Long) {
        viewModelScope.launch {
            val old = db.playlists().byId(id)?.coverPath
            db.playlists().setCover(id, Playlist.COVER_MOSAIC, "")
            withContext(Dispatchers.IO) {
                if (!old.isNullOrEmpty()) File(old).delete()
                coverFile(id).delete()
            }
        }
    }

    override fun renamePlaylist(id: Long, name: String) {
        val all = playlists.value.map { it.playlist }
        val self = all.firstOrNull { it.id == id }?.name
        val err = EqCurve.nameError(name, all.map { it.name }, self)
        if (err != null) { notice(err); return }
        val n = name.trim()
        viewModelScope.launch { db.playlists().rename(id, n) }
        showDialog(null)
    }

    override fun deletePlaylist(id: Long) {
        viewModelScope.launch {
            val custom = db.playlists().byId(id)?.coverPath
            db.playlists().delete(id)
            PlaylistImages.deleteFor(getApplication<Application>(), id, custom)
        }
        _ui.update { s -> s.copy(dialog = null, stack = s.stack.filterNot { it == Screen.PlaylistScreen(id) }) }
    }

    override fun movePlaylistItem(playlistId: Long, from: Int, to: Int) {
        viewModelScope.launch { db.playlists().move(playlistId, from, to) }
    }

    override fun removePlaylistItem(playlistId: Long, itemId: Long) {
        viewModelScope.launch { db.playlists().remove(playlistId, itemId) }
    }

    override fun eqEnabled(on: Boolean) = EqEngine.setEnabled(on)
    override fun replayGainEnabled(on: Boolean) = EqEngine.setReplayGainEnabled(on)
    override fun eqPreset(index: Int) = EqEngine.usePreset(index)
    override fun eqBand(band: Int, level: Int) = EqEngine.setBand(band, level)
    override fun eqCurveBand(band: Int, db: Float) = EqEngine.setCurveBand(band, db)
    override fun eqSelectPreset(name: String) = EqEngine.selectCurvePreset(name)
    override fun eqSelectCustom(name: String) = EqEngine.selectCustom(name)
    override fun eqSaveCustom(name: String): String? = EqEngine.saveCustom(name)
    override fun eqRenameCustom(old: String, name: String): String? = EqEngine.renameCustom(old, name)
    override fun eqDeleteCustom(name: String) = EqEngine.deleteCustom(name)
    override fun eqUpdateCustom() = EqEngine.updateCustom()

    // ---- favourites, visualizer, playlists page

    override fun toggleFavourite(uri: String) {
        val on = stats.value[uri]?.favourite != true
        viewModelScope.launch {
            db.stats().ensure(uri)
            db.stats().setFavourite(uri, on)
        }
    }

    override fun requestVisualizer() = request(UiRequest.MicPermission)
    override fun dismissVisualizerPrompt() { vizPromptDismissed = true }

    override fun setListFilter(filter: ListFilter) = _ui.update { it.copy(listFilter = filter) }
    override fun setListSort(sort: ListSort) = _ui.update { it.copy(listSort = sort) }
    override fun togglePin(id: Long) {
        val p = playlists.value.firstOrNull { it.playlist.id == id }?.playlist ?: return
        viewModelScope.launch { db.playlists().setPinned(id, !p.pinned) }
    }

    override fun importPlaylist() = request(UiRequest.PickPlaylistFile)

    /** An M3U / M3U8 / JSON playlist the user picked: matched by path, then tags, then file name. */
    fun onImport(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    // JSON exports can embed artwork, so allow more than a plain path list needs.
                    val bytes = app.contentResolver.openInputStream(uri)?.use { readCapped(it, 64 * 1024 * 1024) } ?: error("unreadable")
                    val playlist = com.oni3xe.oniplayer.export.PlaylistImporter.parse(bytes)
                    // If a scan is running, let it finish before matching against the library.
                    kotlinx.coroutines.withTimeoutOrNull(60_000) { _ui.first { !it.scanning } }
                    val root = rootAbsolute
                    val playlistDir = runCatching {
                        val rootId = prefs.rootUri?.let { DocumentsContract.getTreeDocumentId(Uri.parse(it)) }
                        if (rootId != null && uri.authority == EXTERNAL_STORAGE) SafPaths.relativeDir(rootId, DocumentsContract.getDocumentId(uri)) else null
                    }.getOrNull()

                    // Read the database itself: the UI flow may not have emitted yet when the app has just started.
                    val reader = com.oni3xe.oniplayer.export.TrackIdentityReader.get(app)
                    var tracks = db.tracks().all()
                    fun matchNow(): com.oni3xe.oniplayer.export.ImportResult {
                        val snapshot = tracks
                        return com.oni3xe.oniplayer.export.PlaylistImporter.match(
                            playlist.entries, snapshot, root, playlistDir,
                            identity = { i -> reader.read(snapshot[i]) },
                        )
                    }
                    var matched = matchNow()
                    // Files may have been added since the last scan (or the new install has not scanned yet).
                    val tree = prefs.rootUri
                    if (matched.unmatched.isNotEmpty() && tree != null && !_ui.value.scanning) {
                        _ui.update { it.copy(scanning = true, scanStatus = "SCANNING") }
                        try {
                            val status = runCatching { scanner.scan(Uri.parse(tree)) }
                            status.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                            _ui.update { it.copy(scanStatus = status.fold(
                                { "" + it.total + " FILES  +" + it.added + "  ~" + it.updated + "  -" + it.removed },
                                { "SCAN FAILED: " + it.javaClass.simpleName },
                            )) }
                        } finally {
                            _ui.update { it.copy(scanning = false) }
                        }
                        val refreshed = db.tracks().all()
                        if (refreshed != tracks) {
                            tracks = refreshed
                            matched = matchNow()
                        }
                    }
                    reader.save()
                    val name = displayName(uri)?.substringBeforeLast('.')?.ifBlank { null } ?: playlist.name ?: "Imported"
                    val allMatched = matched.unmatched.isEmpty()
                    if (allMatched) saveImportedPlaylist(name, matched.matched.map { tracks[it].uri })
                    Dialog.ImportResult(
                        name = name,
                        entries = playlist.entries,
                        decisions = matched.decisions,
                        library = tracks,
                        saved = allMatched,
                    )
                }
            }
            result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            result.fold(
                { r -> _ui.update { it.copy(dialog = r) } },
                { notice("!! IMPORT FAILED: " + it.javaClass.simpleName) },
            )
        }
    }

    private suspend fun saveImportedPlaylist(name: String, uris: List<String>) {
        db.withTransaction<Unit> {
            val id = db.playlists().insert(Playlist(name = name, editedAt = System.currentTimeMillis()))
            if (uris.isNotEmpty()) db.playlists().add(id, uris)
        }
    }

    override fun finishPlaylistImport(name: String, uris: List<String>) {
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val existing = db.tracks().all().mapTo(HashSet()) { it.uri }
                    check(uris.all { it in existing }) { "A selected track is no longer in the library" }
                    saveImportedPlaylist(name, uris)
                }
            }
            result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            result.fold(
                { notice("IMPORTED " + name.uppercase() + " · " + uris.size + " TRACKS") },
                { notice("!! IMPORT FAILED: " + (it.message ?: it.javaClass.simpleName)) },
            )
        }
    }

    // ---- create flow

    override fun startCreate(seedUris: List<String>) {
        _ui.update { it.copy(create = CreateUi(selected = seedUris.distinct(), seed = if (seedUris.isEmpty()) SeedChoice.Empty else SeedChoice.Queue)) }
        open(Screen.CreateName)
    }

    override fun startAddTo(listId: Long) {
        val v = playlists.value.firstOrNull { it.playlist.id == listId } ?: return
        _ui.update { it.copy(create = CreateUi(name = v.playlist.name, targetId = listId)) }
        open(Screen.CreateTracks)
    }

    override fun updateCreate(change: (CreateUi) -> CreateUi) = _ui.update { it.copy(create = change(it.create)) }

    override fun createSeed(seed: SeedChoice) {
        val c = controller
        val lib = library.value
        val uris: List<String>? = when (seed) {
            SeedChoice.Empty -> emptyList()
            SeedChoice.Queue -> c?.let { ctl -> (0 until ctl.mediaItemCount).map { ctl.getMediaItemAt(it).mediaId } }.orEmpty()
            SeedChoice.Album -> c?.currentMediaItem?.mediaId?.let { lib.byUri[it] }?.let { tr -> lib.album(Library.albumKey(tr))?.tracks?.map { it.uri } }.orEmpty()
            SeedChoice.Search -> null
        }
        updateCreate { it.copy(seed = seed, selected = uris?.distinct() ?: it.selected) }
    }

    override fun pickCoverImage() = request(UiRequest.PickImage(forCover = true))

    override fun createNext() {
        if (_ui.value.create.name.isBlank()) return
        open(Screen.CreateTracks)
    }

    override fun createSave() {
        val c = _ui.value.create
        val target = c.targetId
        if (target != null) {
            viewModelScope.launch {
                val have = playlists.value.firstOrNull { it.playlist.id == target }?.items?.map { it.trackUri }?.toSet().orEmpty()
                val add = c.selected.filter { it !in have }
                if (add.isNotEmpty()) db.playlists().add(target, add)
                _ui.update { s -> s.copy(create = CreateUi(), stack = s.stack.filterNot { it == Screen.CreateTracks }) }
            }
            return
        }
        val name = c.name.trim().ifEmpty { return }
        viewModelScope.launch {
            val cover = when (c.cover) {
                CoverChoice.Mosaic -> Playlist.COVER_MOSAIC
                CoverChoice.Glitch -> Playlist.COVER_GLITCH
                CoverChoice.Image -> if (c.coverImage != null) Playlist.COVER_IMAGE else Playlist.COVER_MOSAIC
            }
            val id = db.playlists().insert(Playlist(name = name, note = c.note.trim(), editedAt = System.currentTimeMillis(), cover = cover))
            if (cover == Playlist.COVER_IMAGE) withContext(Dispatchers.IO) { runCatching { coverFile(id).apply { parentFile?.mkdirs() }.writeBytes(c.coverImage!!) } }
            if (c.selected.isNotEmpty()) db.playlists().add(id, c.selected)
            _ui.update { s ->
                s.copy(
                    create = CreateUi(),
                    stack = s.stack.filterNot { it == Screen.CreateName || it == Screen.CreateTracks } + Screen.PlaylistScreen(id),
                )
            }
        }
    }

    fun coverFile(id: Long): File = File(getApplication<Application>().filesDir, "covers/" + id)

    /** An image the user picked: the new playlist's cover or the editor's replacement artwork. */
    fun onImagePicked(uri: Uri, forCover: Boolean) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)?.use { readCapped(it, TagRepository.MAX_ART) } }.getOrNull() }
            if (bytes == null) { notice("!! IMAGE TOO LARGE OR UNREADABLE (MAX 8 MB)"); return@launch }
            val mime = imageMime(bytes) ?: run { notice("!! NOT A JPEG OR PNG"); return@launch }
            if (forCover) updateCreate { it.copy(cover = CoverChoice.Image, coverImage = bytes) }
            else _ui.update { s -> s.copy(editor = s.editor?.copy(art = EditorArt(bytes, mime, ArtworkChange.Replace(mime, bytes), "FILE"))) }
        }
    }

    // ---- export

    override fun openExport(listId: Long) = _ui.update { it.copy(export = ExportUi(listId)) }
    override fun updateExport(options: ExportOptions) = _ui.update { s -> s.copy(export = s.export?.copy(options = options)) }
    override fun closeExport() = _ui.update { it.copy(export = null) }

    /** Name and tracks of a list (Room playlist or smart list). */
    fun listTracks(id: Long): Pair<String, List<Track>>? {
        val lib = library.value
        SmartList.byId(id)?.let { return it.title to SmartPlaylists.tracks(it, lib.tracks, stats.value) }
        val v = playlists.value.firstOrNull { it.playlist.id == id } ?: return null
        return v.playlist.name to v.items.mapNotNull { lib.byUri[it.trackUri] }
    }

    override fun saveExport() {
        val e = _ui.value.export ?: return
        val (name, _) = listTracks(e.listId) ?: return
        request(UiRequest.SaveExport(PlaylistExporter.fileName(name, e.options.format), e.options.format))
    }

    /** The file the user created with the system picker: render with paths relative to where it is. */
    fun onExportDest(dest: Uri) {
        val e = _ui.value.export ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { s -> s.copy(export = s.export?.copy(busy = true)) }
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val destDir = runCatching {
                        val root = prefs.rootUri?.let { DocumentsContract.getTreeDocumentId(Uri.parse(it)) }
                        if (root != null && dest.authority == EXTERNAL_STORAGE) SafPaths.relativeDir(root, DocumentsContract.getDocumentId(dest)) else null
                    }.getOrNull()
                    val r = render(e.listId, e.options, destDir) ?: error("list gone")
                    app.contentResolver.openOutputStream(dest, "wt")!!.use { it.write(r.bytes) }
                    r.fileName
                }
            }
            _ui.update { s -> s.copy(export = null) }
            ok.fold({ notice("SAVED " + it.uppercase()) }, { notice("!! EXPORT FAILED: " + it.javaClass.simpleName) })
        }
    }

    override fun shareExport() {
        val e = _ui.value.export ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val res = render(e.listId, e.options, DEFAULT_DEST) ?: error("list gone")
                    val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val f = File(dir, res.fileName).apply { writeBytes(res.bytes) }
                    FileProvider.getUriForFile(app, app.packageName + ".exports", f) to res.mime
                }
            }
            r.fold({ (uri, mime) -> request(UiRequest.Share(uri, mime)) }, { notice("!! SHARE FAILED: " + it.javaClass.simpleName) })
        }
    }

    private fun render(listId: Long, options: ExportOptions, destDir: String?): com.oni3xe.oniplayer.export.ExportResult? {
        val (name, tracks) = listTracks(listId) ?: return null
        val byPath = HashMap<String, Track>()
        val reader = com.oni3xe.oniplayer.export.TrackIdentityReader.get(getApplication())
        val entries = tracks.map { t ->
            val id = reader.read(t)
            exportTrack(t).copy(mbid = id.mbids.joinToString(";"), isrc = id.isrc).also { byPath[it.path] = t }
        }
        reader.save()
        val artByAlbum = HashMap<String, ExportArt?>()
        val app = getApplication<Application>()
        return PlaylistExporter.render(
            name, entries, options.copy(extended = true), ExportPlace(rootAbsolute, destDir),
            exportedAtIso = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
        ) { et ->
            val t = byPath[et.path] ?: return@render null
            artByAlbum.getOrPut(Library.albumKey(t)) { embeddedArt(app, t.uri) }
        }
    }

    // ---- tag editor

    override fun openTags(uri: String) {
        val track = library.value.byUri[uri] ?: return
        val albumSize = library.value.album(Library.albumKey(track))?.tracks?.size ?: 1
        _ui.update { it.copy(editor = EditorUi(uri, albumTracks = albumSize, hasBackup = tags.backups.has(uri)), dialog = null) }
        open(Screen.TagEditor(uri))
        loadEditor(track)
    }

    private fun loadEditor(track: Track) {
        viewModelScope.launch {
            val r = runCatching { tags.read(track.uri, track.fileName) }
            _ui.update { s ->
                val e = s.editor?.takeIf { it.uri == track.uri } ?: return@update s
                s.copy(
                    editor = r.fold(
                        { ft ->
                            e.copy(
                                loading = false, original = ft.fields, edited = ft.fields, art = EditorArt(ft.art, ft.artMime),
                                tagKind = ft.tagKind, format = ft.format.ifEmpty { track.fileName.substringAfterLast('.').uppercase() },
                                hasBackup = tags.backups.has(track.uri), writing = false, error = null,
                            )
                        },
                        { err -> e.copy(loading = false, error = "!! CAN'T READ TAGS: " + (err.javaClass.simpleName.ifEmpty { "ERROR" }).uppercase()) },
                    ),
                )
            }
        }
    }

    override fun editTag(field: TagField, value: String) = _ui.update { s -> s.copy(editor = s.editor?.let { it.copy(edited = it.edited.with(field, value)) }) }

    override fun editorOption(keepBackup: Boolean?, applyAlbum: Boolean?) = _ui.update { s ->
        s.copy(editor = s.editor?.let { it.copy(keepBackup = keepBackup ?: it.keepBackup, applyAlbum = applyAlbum ?: it.applyAlbum) })
    }

    override fun replaceArtFromFile() = request(UiRequest.PickImage(forCover = false))

    override fun useFolderArt() {
        val e = _ui.value.editor ?: return
        val track = library.value.byUri[e.uri] ?: return
        val root = prefs.rootUri ?: return
        viewModelScope.launch {
            val img = tags.folderImage(Uri.parse(root), track)
            if (img == null) notice("NO FOLDER.JPG / COVER.JPG NEXT TO THIS FILE")
            else _ui.update { s -> s.copy(editor = s.editor?.copy(art = EditorArt(img.second, img.first, ArtworkChange.Replace(img.first, img.second), "FOLDER"))) }
        }
    }

    override fun removeArt() = _ui.update { s -> s.copy(editor = s.editor?.copy(art = EditorArt(null, null, ArtworkChange.Remove, "REMOVED"))) }

    /** A write waiting for the MediaStore consent prompt. */
    private var pendingWrite: (suspend (Map<String, Uri>) -> Unit)? = null
    private var pendingTargets: Map<String, Uri> = emptyMap()

    override fun writeTags() {
        val e = _ui.value.editor ?: return
        if (e.loading || e.writing || !e.dirty || e.invalid.isNotEmpty()) return
        val lib = library.value
        val track = lib.byUri[e.uri] ?: return
        val changes = e.changes
        val others = if (e.applyAlbum && changes.any { it.field.albumWide }) {
            lib.album(Library.albumKey(track))?.tracks?.filter { it.uri != track.uri }.orEmpty()
        } else emptyList()
        withWriteAccess(listOf(track.uri) + others.map { it.uri }) { targets ->
            _ui.update { s -> s.copy(editor = s.editor?.copy(writing = true)) }
            val result = runCatching {
                tags.write(track, targets.getValue(track.uri), e.edited, e.art.change, e.keepBackup)
                for (o in others) {
                    val cur = tags.read(o.uri, o.fileName).fields
                    tags.write(o, targets.getValue(o.uri), TagEdits.applyAlbumFields(changes, cur), ArtworkChange.Keep, e.keepBackup)
                }
            }
            (listOf(track) + others).forEach { ArtCache.invalidate(it.uri) }
            result.fold(
                { notice("TAGS WRITTEN · " + (1 + others.size) + (if (others.isEmpty()) " FILE" else " FILES")); loadEditor(track) },
                { err ->
                    _ui.update { s -> s.copy(editor = s.editor?.copy(writing = false)) }
                    notice("!! WRITE FAILED: " + (err.message ?: err.javaClass.simpleName).take(80).uppercase())
                },
            )
        }
    }

    override fun revertTags() {
        val e = _ui.value.editor ?: return
        if (e.dirty) {
            _ui.update { s -> s.copy(editor = s.editor?.copy(edited = e.original, art = e.art.copy(change = ArtworkChange.Keep).let { a -> if (e.art.change == ArtworkChange.Keep) a else a.copy(bytes = null) })) }
            if (e.art.change != ArtworkChange.Keep) library.value.byUri[e.uri]?.let { loadEditor(it) }
            return
        }
        if (!e.hasBackup) return
        val track = library.value.byUri[e.uri] ?: return
        withWriteAccess(listOf(track.uri)) { targets ->
            _ui.update { s -> s.copy(editor = s.editor?.copy(writing = true)) }
            val r = runCatching { tags.restore(track, targets.getValue(track.uri)) }
            ArtCache.invalidate(track.uri)
            r.fold(
                { notice(if (it) "ORIGINAL TAGS RESTORED" else "NO BACKUP"); loadEditor(track) },
                { err -> _ui.update { s -> s.copy(editor = s.editor?.copy(writing = false)) }; notice("!! RESTORE FAILED: " + err.javaClass.simpleName.uppercase()) },
            )
        }
    }

    /** Resolves write access for [uris]: direct, one MediaStore consent prompt (API 30+), or a read-only notice. */
    private fun withWriteAccess(uris: List<String>, block: suspend (Map<String, Uri>) -> Unit) {
        val t = tags.targets(uris)
        when {
            t.readOnly.isNotEmpty() -> notice("!! FOLDER IS READ-ONLY · RE-PICK IT IN SETTINGS TO ALLOW TAG EDITS")
            t.sender != null -> {
                pendingTargets = t.direct + t.consent
                pendingWrite = block
                request(UiRequest.WriteConsent(t.sender))
            }
            else -> viewModelScope.launch { block(t.direct) }
        }
    }

    fun onWriteConsent(granted: Boolean) {
        val block = pendingWrite
        val targets = pendingTargets
        pendingWrite = null
        pendingTargets = emptyMap()
        if (block == null) return
        if (!granted) { notice("WRITE CANCELLED · FILES NOT CHANGED"); return }
        viewModelScope.launch { block(targets) }
    }

    private fun label(tree: Uri): String =
        runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "/" } }.getOrDefault(tree.toString())

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
        /** Preview and share assume the playlist lives in <root>/Playlists. */
        const val DEFAULT_DEST = "Playlists"

        fun pathOf(t: Track): String = if (t.folder.isEmpty()) t.fileName else t.folder + "/" + t.fileName

        fun exportTrack(t: Track) = ExportTrack(t.title, t.artist, t.album, t.albumArtist, t.trackNo, t.discNo, t.durationMs, pathOf(t), size = t.size)

        fun imageMime(b: ByteArray): String? = when {
            b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
            b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> "image/png"
            else -> null
        }

        fun embeddedArt(app: Application, uri: String): ExportArt? {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(app, Uri.parse(uri))
                r.embeddedPicture?.let { b -> ExportArt(imageMime(b) ?: "image/jpeg", b) }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }
    }
}

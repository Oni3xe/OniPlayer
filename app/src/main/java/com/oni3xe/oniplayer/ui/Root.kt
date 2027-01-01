package com.oni3xe.oniplayer.ui

import android.content.ComponentName
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.playback.AudioSession
import com.oni3xe.oniplayer.playback.VisualizerEngine
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.ChromekitTheme
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.playback.EqEngine
import com.oni3xe.oniplayer.playback.EqUi
import com.oni3xe.oniplayer.playback.PlaybackService
import com.oni3xe.oniplayer.data.Prefs
import kotlinx.coroutines.delay

@Composable
fun OniRoot(vm: OniViewModel) {
    val theme = rememberOniTheme()
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val eq by EqEngine.state.collectAsStateWithLifecycle()
    val controller = rememberController()
    DisposableEffect(controller) {
        vm.controller = controller
        onDispose { if (vm.controller === controller) vm.controller = null }
    }
    // The position ticks twice a second; it lives in its own state so a tick redraws the seek and deck bars, not the screen.
    val position = remember { mutableLongStateOf(0L) }
    val player = rememberPlayerUi(controller, lib, position)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Read + write when the provider grants both (the tag editor writes files); read-only otherwise.
            val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, rw) }
                .onFailure { runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            vm.setRoot(uri)
        }
    }

    // RECORD_AUDIO for the reactive visualizers: asked only after a tap on the fan or picking Spectrum / Glow,
    // never at launch and never again automatically after a denial.
    val vizStore = remember { VizStore(Prefs(context).raw) }
    var vizStyle by remember { mutableStateOf(vizStore.load()) }
    var perm by remember {
        mutableStateOf(
            VizPermission.State(
                granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
                denied = vizStore.denied,
            ),
        )
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        perm = VizPermission.systemResult(perm, ok)
        vizStore.denied = !ok
    }
    LaunchedEffect(perm.step) { if (perm.step == VizPermission.Step.System) mic.launch(Manifest.permission.RECORD_AUDIO) }
    val saveLaunchers = ExportFormat.entries.associateWith { f ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(f.mime)) { uri -> if (uri != null) vm.onExportDest(uri) }
    }
    var pendingImageFor by remember { mutableStateOf<Long?>(null) }
    val playlistImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = pendingImageFor
        if (uri != null && id != null) vm.playlistImagePicked(id, uri.toString())
        pendingImageFor = null
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.onImport(uri) }
    var imageForCover by remember { mutableStateOf(true) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.onImagePicked(uri, imageForCover) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r -> vm.onWriteConsent(r.resultCode == android.app.Activity.RESULT_OK) }
    LaunchedEffect(vm) {
        vm.requests.collect { r ->
            runCatching {
                when (r) {
                    UiRequest.MicPermission -> mic.launch(Manifest.permission.RECORD_AUDIO)
                    is UiRequest.SaveExport -> saveLaunchers.getValue(r.format).launch(r.fileName)
                    is UiRequest.Share -> context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType(r.mime).putExtra(Intent.EXTRA_STREAM, r.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            "Share playlist",
                        ),
                    )
                    is UiRequest.PickPlaylistImage -> {
                        pendingImageFor = r.id
                        playlistImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    is UiRequest.PickImage -> { imageForCover = r.forCover; imagePicker.launch(arrayOf("image/jpeg", "image/png")) }
                    UiRequest.PickPlaylistFile -> importer.launch(arrayOf("application/json", "audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "application/x-mpegurl", "text/plain", "application/octet-stream"))
                    is UiRequest.WriteConsent -> consent.launch(IntentSenderRequest.Builder(r.sender).build())
                }
            }
        }
    }

    // The Visualizer runs only while Now Playing is on screen, playing, the app is started and the mic is granted.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifeState by lifecycle.currentStateFlow.collectAsState()
    val session by AudioSession.id.collectAsState()
    val onNow = ui.screen == Screen.NowPlaying
    val runViz = onNow && perm.granted && vizStyle != VizStyle.None && player.isPlaying && lifeState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(runViz, session) { if (runViz) VisualizerEngine.start(session) else VisualizerEngine.stop() }
    DisposableEffect(Unit) { onDispose { VisualizerEngine.stop() } }
    val vizMode by VisualizerEngine.mode.collectAsState()
    // The live bands arrive ~20 times a second. They are never read here: the draw lambdas read this state, so a
    // frame redraws the visualizer and does not recompose the app.
    val levelsState = VisualizerEngine.levels.collectAsState()
    val levelsNow = remember(levelsState) { { levelsState.value } }
    val live = vizMode == VisualizerEngine.Mode.Live
    val denied = !perm.granted && perm.denied
    val explain = perm.step == VizPermission.Step.Explain
    val visual = remember(levelsNow, live, denied, vizStyle, explain, perm.granted) {
        VisualUi(levelsNow = levelsNow, live = live, prompt = false, denied = denied, style = vizStyle, explain = explain, granted = perm.granted)
    }
    val rootAbsolute = remember(ui.rootLabel) { vm.rootAbsolute }
    val coverDir = remember { java.io.File(context.filesDir, "covers").path }
    val extras = remember(stats, visual, rootAbsolute, coverDir) {
        OniExtras(stats = stats, visual = visual, rootAbsolute = rootAbsolute, coverDir = coverDir)
    }

    val actions = remember(vm) {
        object : OniActions by vm {
            override fun pickFolder() = picker.launch(null)
            override fun setVizStyle(style: VizStyle) {
                vizStyle = style
                vizStore.save(style)
                if (style.reactive) perm = VizPermission.onReactiveTap(perm)
            }
            override fun vizReactiveTap() { if (vizStyle.reactive) perm = VizPermission.onReactiveTap(perm) }
            override fun vizExplainAccepted() { perm = VizPermission.explainAccepted(perm) }
            override fun vizExplainDismissed() { perm = VizPermission.explainDismissed(perm) }
            override fun vizRetryPermission() { perm = VizPermission.manualRetry(perm) }
            override fun exitApp() { context.findActivity()?.finish() }
        }
    }
    val favourites = remember(stats) { stats.filterValues { it.favourite }.keys }
    ChromekitTheme(theme) {
      CompositionLocalProvider(LocalFavourites provides favourites) {
        OniBars()
        HudWindow(
            modifier = Modifier.safeDrawingPadding().padding(8.dp),
            backdrop = { ThemeBackdrop(theme) },
        ) {
            CompositionLocalProvider(LocalPlaybackPosition provides position) {
                OniContent(ui, lib, playlists, player, eq, vm.hasRoot, actions, themeState = theme, extras = extras)
            }
        }
      }
    }
}

/**
 * Everything inside the HUD window; pure state in, actions out (screenshot tests render this).
 *
 * Navigation is the Command Strip (concept B, see [PaneHost]): pane roots ([Nav.paneOf]) render in
 * the swipeable pager under the strip; detail pages render on their own with their header and Back
 * dock. The route is [AppUi.stack] in the ViewModel.
 */
@Composable
fun OniContent(
    ui: AppUi,
    lib: Library,
    playlists: List<PlaylistView>,
    player: PlayerUi,
    eq: EqUi?,
    hasRoot: Boolean,
    a: OniActions,
    themeState: ChromekitThemeState? = null,
    extras: OniExtras = OniExtras(),
) {
    // The Playlists rows are built once per data change here, above the pager: the Lists page is disposed whenever the
    // user leaves it, and used to rebuild every list (and sort the smart lists) on the main thread on each open.
    val lists = remember(playlists, lib, extras.stats) { listSummaries(playlists, lib, extras) }
    // System Back is always handled here: the app never closes without the exit prompt (see [afterBack]).
    val favs = remember(extras.stats) { extras.stats.filterValues { it.favourite }.keys }
    // Scroll positions live here, above the pager, so they survive leaving and reopening a pane or a Library tab.
    val scrolls = remember { ListScrollStates() }
    CompositionLocalProvider(LocalFavourites provides favs, LocalArtFxFrame provides extras.frameMs, LocalListScrolls provides scrolls) {
    BackHandler(enabled = true) { a.back() }
    // Each screen is a Page: header, tabs (main pages), body, mini player (browse-type pages), dock.
    val mini: @Composable () -> Unit = { if (ui.screen.showsMini && player.hasItem) MiniPlayer(player, a, ui.playContext) }
    CompositionLocalProvider(LocalMiniPlayer provides mini) {
        val overlay = remember { HudOverlayState() }
        CompositionLocalProvider(LocalHudOverlay provides overlay) {
        ProvideLandscape {
          Box(Modifier.fillMaxSize().hudBackdrop(overlay.open || ui.dialog != null || (ui.export != null && ui.screen is Screen.PlaylistScreen))) {
            val pane = Nav.paneOf(ui.screen)
            if (pane != null) {
                PaneHost(pane, ui, lib, playlists, player, eq, hasRoot, a, themeState, extras, lists)
            } else when (val s = ui.screen) {
                is Screen.ArtistScreen -> ArtistDetail(s.name, lib, a)
                is Screen.AlbumScreen -> AlbumDetail(s.key, lib, a)
                Screen.Search -> SearchScreen(ui.query, lib, a)
                is Screen.PlaylistScreen -> PlaylistDetail(s.id, playlists, lib, a, ui, extras, lists)
                is Screen.CropCover -> CropCoverScreen(s.playlistId, s.uri, a)
                Screen.CreateName -> CreateNameScreen(ui, lib, player, a)
                Screen.CreateTracks -> CreateTracksScreen(ui, lib, a)
                is Screen.TagEditor -> TagEditorScreen(ui.editor?.takeIf { it.uri == s.uri }, lib, a)
                else -> Unit
            }
          }
            ui.export?.let { e -> if (ui.screen is Screen.PlaylistScreen) ExportSheet(e, playlists, lib, a, extras) }
        }
        }
    }
    OniDialogs(ui.dialog, playlists, a)
    }
}

@Composable
private fun rememberController(): MediaController? {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, MoreExecutors.directExecutor())
        onDispose {
            controller = null
            MediaController.releaseFuture(future)
        }
    }
    return controller
}

/** Snapshot of the controller: queue on player events, position on a 500 ms tick. */
@Composable
private fun rememberPlayerUi(controller: MediaController?, lib: Library, position: androidx.compose.runtime.MutableLongState): PlayerUi {
    var state by remember { mutableStateOf(PlayerUi()) }
    LaunchedEffect(controller, lib) {
        val c = controller ?: return@LaunchedEffect
        // The queue is walked only when it can have changed; a play/pause or loading event reuses the last list, so a
        // long queue is not rebuilt on the main thread for every player event.
        var queue = emptyList<QueueEntry>()
        fun read(rebuildQueue: Boolean = true): PlayerUi {
            if (rebuildQueue) queue = (0 until c.mediaItemCount).map { i ->
                val item = c.getMediaItemAt(i)
                val tr = lib.byUri[item.mediaId]
                QueueEntry(item.mediaId, tr?.title ?: item.mediaMetadata.title?.toString().orEmpty(), tr?.artist ?: item.mediaMetadata.artist?.toString().orEmpty())
            }
            val item = c.currentMediaItem
            val tr = item?.mediaId?.let { lib.byUri[it] }
            return PlayerUi(
                current = tr,
                title = tr?.title ?: item?.mediaMetadata?.title?.toString().orEmpty(),
                artist = tr?.artist ?: item?.mediaMetadata?.artist?.toString().orEmpty(),
                album = tr?.album ?: item?.mediaMetadata?.albumTitle?.toString().orEmpty(),
                uri = item?.mediaId,
                isPlaying = c.isPlaying,
                positionMs = c.currentPosition,
                durationMs = c.duration.takeIf { it > 0 } ?: (tr?.durationMs ?: 0),
                shuffle = c.shuffleModeEnabled,
                repeat = c.repeatMode,
                queue = queue,
                index = if (queue.isEmpty()) -1 else c.currentMediaItemIndex,
            )
        }
        state = read()
        position.longValue = state.positionMs
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state = read(rebuildQueue = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_PLAYLIST_METADATA_CHANGED))
                position.longValue = state.positionMs
            }
        }
        c.addListener(listener)
        try {
            while (true) {
                delay(500)
                position.longValue = c.currentPosition
                if (c.isPlaying != state.isPlaying) state = state.copy(isPlaying = c.isPlaying)
            }
        } finally {
            c.removeListener(listener)
        }
    }
    return state
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

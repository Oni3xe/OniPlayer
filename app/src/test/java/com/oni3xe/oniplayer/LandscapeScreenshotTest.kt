package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import androidx.compose.runtime.Composable
import com.oni3xe.chromekit.HudBackConfirmPanel
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.oniplayer.data.Library
import com.oni3xe.oniplayer.data.Playlist
import com.oni3xe.oniplayer.data.PlaylistItem
import com.oni3xe.oniplayer.playback.EqBand
import com.oni3xe.oniplayer.playback.EqUi
import com.oni3xe.oniplayer.ui.AppUi
import com.oni3xe.oniplayer.ui.Dialog
import com.oni3xe.oniplayer.ui.OniActions
import com.oni3xe.oniplayer.ui.NamePromptPanel
import com.oni3xe.oniplayer.ui.OniContent
import com.oni3xe.oniplayer.ui.PlayerUi
import com.oni3xe.oniplayer.ui.PlaylistView
import com.oni3xe.oniplayer.ui.QueueEntry
import com.oni3xe.oniplayer.ui.Screen
import com.oni3xe.oniplayer.ui.Tab
import com.oni3xe.oniplayer.data.SmartList
import com.oni3xe.oniplayer.data.TrackStats
import com.oni3xe.oniplayer.export.ExportFormat
import com.oni3xe.oniplayer.export.ExportOptions
import com.oni3xe.oniplayer.export.PathMode
import com.oni3xe.oniplayer.playback.Spectrum
import com.oni3xe.oniplayer.tags.TagFields
import com.oni3xe.oniplayer.ui.CreateUi
import com.oni3xe.oniplayer.ui.EditorUi
import com.oni3xe.oniplayer.ui.ExportUi
import com.oni3xe.oniplayer.ui.ListFilter
import com.oni3xe.oniplayer.ui.OniExtras
import com.oni3xe.oniplayer.ui.PlayContext
import com.oni3xe.oniplayer.ui.SeedChoice
import com.oni3xe.oniplayer.ui.VisualUi
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real app screens ([OniContent]) with a seeded fake library (no emulator needed).
 * PNGs go to build/reports/shots, or -Doniplayer.shots=DIR.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w800dp-h360dp-xhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class LandscapeScreenshotTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterRoborazziActivity()).around(rule)

    private val lib = Library(FAKE_TRACKS)
    private val album = lib.albums.first { it.title == "Never Fade Away" }
    private val player = PlayerUi(
        current = album.tracks[0], title = album.tracks[0].title, artist = album.tracks[0].artist, album = album.title,
        uri = album.tracks[0].uri, isPlaying = true, positionMs = 83_000, durationMs = album.tracks[0].durationMs,
        shuffle = true, repeat = 2,
        queue = album.tracks.map { QueueEntry(it.uri, it.title, it.artist) } + lib.albums.first { it.title == "Night City Radio" }.tracks.map { QueueEntry(it.uri, it.title, it.artist) },
        index = 0,
    )
    private val eq = EqUi(
        enabled = true,
        bands = listOf(EqBand(60, 300), EqBand(230, 100), EqBand(910, -200), EqBand(3600, 400), EqBand(14000, 600)),
        minLevel = -1500, maxLevel = 1500,
        presets = listOf("Normal", "Classical", "Dance", "Flat", "Folk", "Heavy Metal", "Hip Hop", "Jazz", "Pop", "Rock"),
        preset = -1,
    )
    private val playlists = listOf(PlaylistView(Playlist(1, "Night drive"), FAKE_TRACKS.take(4).mapIndexed { i, t -> PlaylistItem(i + 1L, 1, t.uri, i) }))

    /** Every screen is rendered at 360dp and 411dp wide (`screens/360/`, `screens/411/` when -Doniplayer.shots is set). */
    /** Pinned clock and spectrum frame so shots are stable. */
    private val lstill = OniExtras(frameMs = 1_200, now = LNOW, stats = LSTATS)
    private val still get() = lstill

    private fun shot(name: String, ui: AppUi, expect: String, dialog: Boolean = false, extras: OniExtras = still, p: PlayerUi = player, act: (() -> Unit)? = null, eqUi: EqUi = eq) {
        LANDSCAPE.forEachIndexed { i, (w, h) ->
            org.robolectric.RuntimeEnvironment.setQualifiers("w" + w + "dp-h" + h + "dp-xhdpi")
            shotAt("$w", name, ui, expect, dialog, i, extras, p, act, eqUi)
        }
    }

    private fun shotAt(width: String, name: String, ui: AppUi, expect: String, dialog: Boolean, run: Int, extras: OniExtras, p: PlayerUi, act: (() -> Unit)? = null, eqUi: EqUi = eq) {
        // A focused text field blinks its cursor forever; freeze the clock for window shots.
        if (dialog) rule.mainClock.autoAdvance = false
        rule.setContent {
            CybrTheme {
                HudWindow(
                    modifier = Modifier.padding(8.dp),
                    backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) },
                ) {
                    OniContent(ui, lib, playlists, p, eqUi, hasRoot = true, a = object : OniActions {}, extras = extras)
                }
            }
        }
        act?.invoke()
        if (dialog) rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onAllNodesWithText(expect, substring = true, ignoreCase = true).onFirst().assertExists()
        val dir = File(System.getProperty("oniplayer.shots").takeUnless { it.isNullOrBlank() } ?: "build/reports/shots", "land-" + width)
        dir.mkdirs()
        val file = File(dir, name)
        if (dialog) captureScreenRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        else rule.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("missing $file", file.isFile && file.length() > 0)
    }

    /** A window body drawn inline (Robolectric never idles a text field inside a Dialog window). */
    private fun panelShot(name: String, content: @Composable () -> Unit) {
        LANDSCAPE.forEach { (w, h) ->
            org.robolectric.RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-xhdpi")
            panelShotAt("$w", name, content)
        }
    }

    private fun panelShotAt(width: String, name: String, content: @Composable () -> Unit) {
        rule.setContent {
            CybrTheme {
                Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg).padding(24.dp)) { content() }
            }
        }
        rule.waitForIdle()
        val dir = File(System.getProperty("oniplayer.shots").takeUnless { it.isNullOrBlank() } ?: "build/reports/shots", "land-" + width)
        dir.mkdirs()
        val file = File(dir, name)
        rule.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("missing $file", file.isFile && file.length() > 0)
    }

    private val nowUi = AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying))
    @Test fun browseArtists() = shot("browse-artists.png", AppUi(tab = Tab.Artists), "Kerry Eurodyne")
    @Test fun browseSongs() = shot("browse-songs.png", AppUi(tab = Tab.Songs), "Black Dog")
    @Test fun browseFolders() = shot("browse-folders.png", AppUi(tab = Tab.Folders), "FOLDER")
    @Test fun settings() = shot("settings.png", AppUi(stack = listOf(Screen.Browse, Screen.Settings), rootLabel = "Music"), "LIBRARY")
    @Test fun nowPlaying() = shot("now-playing.png", nowUi, "Chippin' In")
    @Test fun nowPlayingPaused() = shot("now-playing-paused.png", nowUi, "Chippin' In", p = player.copy(isPlaying = false))
    @Test fun nowPlayingLive() = shot("now-playing-live.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.Spectrum)))
    @Test fun nowPlayingGlow() = shot("now-playing-glow.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.Glow)))
    @Test fun nowPlayingWaveOutline() = shot("now-playing-wave-outline.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.WaveOutline)))
    @Test fun nowPlayingWaveBars() = shot("now-playing-wave-bars.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.WaveBars)))
    @Test fun nowPlayingHBars() = shot("now-playing-hbars.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.HBars)))
    @Test fun nowPlayingNone() = shot("now-playing-none.png", nowUi, "Chippin' In", extras = lstill.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.None)))
    @Test fun nowPlayingLongTitle() = shot("now-playing-long-title.png", nowUi, "Chippin' In", p = player.copy(title = "Chippin' In (Extended Night City Radio Mix)", artist = "Kerry Eurodyne & The Samurai Collective"))
    @Test fun queue() = shot("queue.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.Queue)), "Chippin' In")
    private val eqLive = eq.copy(backend = com.oni3xe.oniplayer.data.EqBackend.Dynamics, curvePreset = "Heavy Metal", presets = emptyList(), bands = emptyList(), curve = listOf(4f, 3f, 1f, -1f, -2f, 0f, 2f, 4f, 5f, 3f))
    @Test fun equalizer() = shot("eq.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.Eq)), "HEAVY METAL", eqUi = eqLive)
    @Test fun equalizerUnavailable() = shot("eq-unavailable.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.Eq)), "NOT AVAILABLE")
    @Test fun search() = shot("search.png", AppUi(stack = listOf(Screen.Browse, Screen.Search), query = "night"), "Night City Radio")
    @Test fun album() = shot("album.png", AppUi(stack = listOf(Screen.Browse, Screen.AlbumScreen(album.key))), "Black Dog")
    @Test fun artist() = shot("artist.png", AppUi(stack = listOf(Screen.Browse, Screen.ArtistScreen("Kerry Eurodyne"))), "Kerry Eurodyne")
    @Test fun playlists() = shot("playlists.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists)), "Night drive")
    @Test fun playlist() = shot("playlist.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), playContext = PlayContext("Night drive", 1)), "Export")
    @Test fun playlistEditing() = shot("playlist-editing.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), playContext = PlayContext("Night drive", 1), editPlaylistId = 1), "Rename")
    @Test fun createName() = shot("create-1-name.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.CreateName), create = CreateUi(name = "Night drive 2", note = "for the 101", seed = SeedChoice.Queue)), "add tracks")
    @Test fun createTracks() = shot("create-2-tracks.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.CreateName, Screen.CreateTracks), create = CreateUi(name = "Night drive 2", selected = FAKE_TRACKS.take(3).map { it.uri })), "Black Dog")
    @Test fun exportSheet() = shot("export-sheet.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), export = ExportUi(1)), "M3U8")
    @Test fun exportJson() = shot(
        "export-sheet-json.png",
        AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), export = ExportUi(1, ExportOptions(ExportFormat.JSON, PathMode.ABSOLUTE))),
        "JSON", extras = lstill.copy(rootAbsolute = "/storage/emulated/0/Music"),
    )
    @Test fun tagEditor() {
        val t0 = album.tracks[0]
        val orig = TagFields(t0.title, t0.artist, t0.album, "Samurai", "1", "12", "1", "1", "2020", "Rock")
        val editor = EditorUi(t0.uri, loading = false, original = orig, edited = orig.copy(genre = "Darksynth", year = "2077"), tagKind = "VORBIS COMMENT", format = "FLAC", albumTracks = 3, hasBackup = true)
        shot("tag-editor.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.TagEditor(t0.uri)), editor = editor), "Write tags")
    }
    @Test fun vizPicker() = shot("viz-picker.png", nowUi, "VISUALIZER", dialog = true, act = {
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher("opens the visualizer modes") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Visualizer modes" }).performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
    })
    @Test fun exitConfirm() = shot("exit-confirm.png", AppUi(stack = listOf(Screen.NowPlaying), dialog = Dialog.ExitConfirm), "Close the app", dialog = true)
    @Test fun addTo() = shot("add-to-playlist.png", AppUi(dialog = Dialog.AddTo(listOf("x"))), "Night drive", dialog = true)
    @Test fun playlistMenu() = shot("playlist-menu.png", AppUi(dialog = Dialog.PlaylistMenu(1, "Night drive")), "Rename", dialog = true)
    @Test fun rename() = panelShot("rename-playlist.png") { NamePromptPanel("Rename playlist", "Night drive", {}, "Rename", {}, {}) }
    @Test fun backConfirm() = panelShot("back-confirm.png") { HudBackConfirmPanel(onKeepEditing = {}, onDiscard = {}) }
}

private val LANDSCAPE = listOf(640 to 360, 915 to 412)
private const val LNOW = 1_797_000_000_000L
private val LSTATS = FAKE_TRACKS.mapIndexed { i, t -> t.uri to TrackStats(t.uri, playCount = listOf(4, 9, 2, 0, 1, 6, 0, 3, 0)[i], lastPlayedAt = LNOW - i * 3_600_000L, addedAt = LNOW - (9 - i) * 86_400_000L, favourite = i == 0) }.toMap()

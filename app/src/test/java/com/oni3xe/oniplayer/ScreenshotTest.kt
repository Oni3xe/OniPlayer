package com.oni3xe.oniplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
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
@Config(sdk = [33], qualifiers = "w360dp-h780dp-xhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class ScreenshotTest {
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
    private val still = OniExtras(frameMs = 1_200, now = NOW, stats = STATS)

    private fun shot(name: String, ui: AppUi, expect: String, dialog: Boolean = false, extras: OniExtras = still, p: PlayerUi = player) {
        listOf(360 to 780, 411 to 860).forEachIndexed { i, (w, h) ->
            org.robolectric.RuntimeEnvironment.setQualifiers("w" + w + "dp-h" + h + "dp-xhdpi")
            shotAt("$w", name, ui, expect, dialog, i, extras, p)
        }
    }

    private fun shotAt(width: String, name: String, ui: AppUi, expect: String, dialog: Boolean, run: Int, extras: OniExtras, p: PlayerUi) {
        // A focused text field blinks its cursor forever; freeze the clock for window shots.
        if (dialog) rule.mainClock.autoAdvance = false
        rule.setContent {
            CybrTheme {
                HudWindow(
                    modifier = Modifier.padding(8.dp),
                    backdrop = { Box(Modifier.fillMaxSize().background(CybrTheme.tokens.colors.bg)) },
                ) {
                    OniContent(ui, lib, playlists, p, eq, hasRoot = true, a = object : OniActions {}, extras = extras)
                }
            }
        }
        if (dialog) rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onAllNodesWithText(expect, substring = true, ignoreCase = true).onFirst().assertExists()
        val dir = File(System.getProperty("oniplayer.shots").takeUnless { it.isNullOrBlank() } ?: "build/reports/shots", width)
        dir.mkdirs()
        val file = File(dir, name)
        if (dialog) captureScreenRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        else rule.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("missing $file", file.isFile && file.length() > 0)
    }

    /** A window body drawn inline (Robolectric never idles a text field inside a Dialog window). */
    private fun panelShot(name: String, content: @Composable () -> Unit) {
        listOf(360 to 780, 411 to 860).forEach { (w, h) ->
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
        val dir = File(System.getProperty("oniplayer.shots").takeUnless { it.isNullOrBlank() } ?: "build/reports/shots", width)
        dir.mkdirs()
        val file = File(dir, name)
        rule.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("missing $file", file.isFile && file.length() > 0)
    }

    @Test fun navQueue() = shot("nav-queue.png", AppUi(stack = listOf(Screen.Queue)), "Major Crimes")
    @Test fun navEq() = shot("nav-eq.png", AppUi(stack = listOf(Screen.Eq)), "HEAVY METAL")

    @Test fun artists() = shot("browse-artists.png", AppUi(tab = Tab.Artists), "Kerry Eurodyne")
    @Test fun albums() = shot("browse-albums.png", AppUi(tab = Tab.Albums), "Night City Radio")
    @Test fun songs() = shot("browse-songs.png", AppUi(tab = Tab.Songs), "Black Dog")
    @Test fun folders() = shot("browse-folders.png", AppUi(tab = Tab.Folders), "Samurai/")
    @Test fun nowPlaying() = shot("now-playing.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In")

    /** Now Playing with a bright red cover, to check the status plate stays readable on bright art. */
    @Test fun nowPlayingBrightArt() {
        val uri = album.tracks[0].uri
        val bmp = android.graphics.Bitmap.createBitmap(600, 600, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawColor(android.graphics.Color.rgb(214, 40, 48))
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.rgb(255, 150, 120) }
        for (i in 0 until 6) cv.drawRect(40f + i * 90f, 120f + (i % 3) * 60f, 100f + i * 90f, 520f, paint)
        val cache = com.oni3xe.oniplayer.ui.ArtCache
        val f = cache.javaClass.getDeclaredField("cache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val lru = f.get(cache) as android.util.LruCache<String, android.graphics.Bitmap>
        lru.put(uri + "@1024", bmp)
        lru.put(uri + "@192", bmp)
        shot("now-playing-bright.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In")
    }
    @Test fun queue() = shot("queue.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.Queue)), "Major Crimes")
    @Test fun equalizer() = shot("eq.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.Eq)), "HEAVY METAL")
    @Test fun search() = shot("search.png", AppUi(stack = listOf(Screen.Browse, Screen.Search), query = "night"), "Night City Radio")
    @Test fun album() = shot("album.png", AppUi(stack = listOf(Screen.Browse, Screen.AlbumScreen(album.key))), "Black Dog")
    @Test fun artist() = shot("artist.png", AppUi(stack = listOf(Screen.Browse, Screen.ArtistScreen("Kerry Eurodyne"))), "Kerry Eurodyne")
    @Test fun settings() = shot("settings.png", AppUi(stack = listOf(Screen.Browse, Screen.Settings), rootLabel = "Music"), "LIBRARY")
    @Test fun playlists() = shot("playlists.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists)), "Night drive")
    @Test fun playlist() = shot("playlist.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), playContext = PlayContext("Night drive", 1)), "Export")
    @Test fun nowPlayingPaused() = shot("now-playing-paused.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In", p = player.copy(isPlaying = false))
    @Test fun nowPlayingLive() = shot(
        "now-playing-live.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying), playContext = PlayContext("Night drive", 1)), "Chippin' In",
        extras = still.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true)),
    )
    @Test fun nowPlayingHBars() = shot(
        "now-playing-hbars.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In",
        extras = still.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.HBars)),
    )
    @Test fun nowPlayingHBarsPaused() = shot(
        "now-playing-hbars-paused.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In",
        extras = still.copy(visual = VisualUi(levels = Spectrum.simulated(4_321), live = true, style = com.oni3xe.oniplayer.ui.VizStyle.HBars)), p = player.copy(isPlaying = false),
    )
    @Test fun nowPlayingMicPrompt() = shot(
        "now-playing-mic-prompt.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying)), "Chippin' In",
        // The automatic mic prompt is gone: RECORD_AUDIO is only asked after a tap on the fan.
        extras = still.copy(visual = VisualUi(prompt = true)),
    )
    @Test fun smartLists() = shot("playlists-smart.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists), listFilter = ListFilter.Smart), "Most Played")
    @Test fun mostPlayed() = shot("playlist-most-played.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(SmartList.MostPlayed.id))), "Black Dog")
    @Test fun createName() = shot("create-1-name.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.CreateName), create = CreateUi(name = "Night drive 2", note = "for the 101", seed = SeedChoice.Queue)), "add tracks")
    @Test fun createTracks() = shot(
        "create-2-tracks.png",
        AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.CreateName, Screen.CreateTracks), create = CreateUi(name = "Night drive 2", selected = FAKE_TRACKS.take(3).map { it.uri })),
        "Black Dog",
    )
    @Test fun exportSheet() = shot("export-sheet.png", AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), export = ExportUi(1)), "M3U8")
    @Test fun exportJson() = shot(
        "export-sheet-json.png",
        AppUi(stack = listOf(Screen.Browse, Screen.Playlists, Screen.PlaylistScreen(1)), export = ExportUi(1, ExportOptions(ExportFormat.JSON, PathMode.ABSOLUTE))),
        "JSON",
        extras = still.copy(rootAbsolute = "/storage/emulated/0/Music"),
    )
    @Test fun tagEditor() {
        val t0 = album.tracks[0]
        val orig = TagFields(t0.title, t0.artist, t0.album, "Samurai", "1", "12", "1", "1", "2020", "Rock")
        val editor = EditorUi(t0.uri, loading = false, original = orig, edited = orig.copy(genre = "Darksynth", year = "2077"), tagKind = "VORBIS COMMENT", format = "FLAC", albumTracks = 3, hasBackup = true)
        shot("tag-editor.png", AppUi(stack = listOf(Screen.Browse, Screen.NowPlaying, Screen.TagEditor(t0.uri)), editor = editor), "Write tags")
    }
    @Test fun settingsTab() = shot("settings-long.png", AppUi(stack = listOf(Screen.Browse, Screen.Settings), rootLabel = "Music", scanStatus = "1,204 TRACKS INDEXED"), "LIBRARY")
    @Test fun exitConfirm() = shot("exit-confirm.png", AppUi(stack = listOf(Screen.NowPlaying), dialog = Dialog.ExitConfirm), "Close the app", dialog = true)
    @Test fun addTo() = shot("add-to-playlist.png", AppUi(dialog = Dialog.AddTo(listOf("x"))), "Night drive", dialog = true)
    @Test fun rename() = panelShot("rename-playlist.png") {
        NamePromptPanel("Rename playlist", "Night drive", {}, "Rename", {}, {})
    }
    @Test fun backConfirm() = panelShot("back-confirm.png") {
        HudBackConfirmPanel(onKeepEditing = {}, onDiscard = {})
    }
}

private const val NOW = 1_797_000_000_000L
private val STATS = FAKE_TRACKS.mapIndexed { i, t -> t.uri to TrackStats(t.uri, playCount = listOf(4, 9, 2, 0, 1, 6, 0, 3, 0)[i], lastPlayedAt = NOW - i * 3_600_000L, addedAt = NOW - (9 - i) * 86_400_000L, favourite = i == 0) }.toMap()

@OptIn(ExperimentalRoborazziApi::class)
internal class RegisterRoborazziActivity : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            registerRoborazziActivityToRobolectricIfNeeded()
            base.evaluate()
        }
    }
}

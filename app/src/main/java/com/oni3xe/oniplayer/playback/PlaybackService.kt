package com.oni3xe.oniplayer.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.oni3xe.oniplayer.MainActivity
import com.oni3xe.oniplayer.data.OniDb
import com.oni3xe.oniplayer.data.PlayCountRule
import com.oni3xe.oniplayer.data.QueueState
import com.oni3xe.oniplayer.data.QueueStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ExoPlayer in a MediaSessionService: background playback with notification and lock-screen
 * controls (Media3 defaults: play/pause, prev, next, seek).
 *
 * Audio path:
 * - Custom [DefaultRenderersFactory] with [DefaultAudioSink] float output enabled (32-bit float PCM
 *   at the source sample rate, preserving 24-bit FLAC/ALAC dynamic range without 16-bit truncation
 *   or needless resampling).
 * - In-process [FloatEqAudioProcessor] for bit-transparent bypass when flat and clipping-free
 *   headroom-compensated EQ + optional peak-protected ReplayGain when active.
 * - Decoder fallback enabled so high-res FLAC/ALAC falls back cleanly if a platform codec rejects it.
 * - Gapless playback preserved across MediaItem transitions via DefaultExtractorsFactory.
 * - Audio focus ducks strictly by attenuation (never > 1.0 gain) and becoming-noisy pauses.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = MainScope()
    private var session: MediaSession? = null
    private lateinit var store: QueueStore
    private var restored = false

    // Play counting (Most Played): time actually heard of the current item, counted once per play.
    private var countedId: String? = null
    private var heardMs = 0L
    private var counted = false

    override fun onCreate() {
        super.onCreate()
        store = QueueStore(File(filesDir, "queue.txt"))
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(true)
                .setAudioProcessors(arrayOf(EqEngine.processor))
                .build()
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this, extractorsFactory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        if (com.oni3xe.oniplayer.BuildConfig.FRAME_LOG) PlaybackDiag.attach(player)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(mediaItems.map { it.withPlayableUri() }.toMutableList())
            })
            .build()
        EqEngine.attach(this, player.audioSessionId)
        AudioSession.id.value = player.audioSessionId
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                EqEngine.attach(this@PlaybackService, audioSessionId)
                AudioSession.id.value = audioSessionId
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                countedId = mediaItem?.mediaId
                heardMs = 0
                counted = false
                EqEngine.setTrackReplayGain(null)
            }

            override fun onMetadata(metadata: Metadata) {
                ReplayGainParser.fromMetadata(metadata)?.let { EqEngine.setTrackReplayGain(it) }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueUris = null
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                    )
                ) save()
            }
        })
        restore(player)
        scope.launch {
            while (true) {
                delay(3_000)
                if (player.isPlaying) save()
            }
        }
        scope.launch {
            var last = android.os.SystemClock.elapsedRealtime()
            while (true) {
                delay(1_000)
                val now = android.os.SystemClock.elapsedRealtime()
                val id = player.currentMediaItem?.mediaId
                if (id != countedId) { countedId = id; heardMs = 0; counted = false }
                if (player.isPlaying && id != null && !counted) {
                    heardMs += (now - last).coerceIn(0, 2_000)
                    if (PlayCountRule.counts(heardMs, player.duration.takeIf { it > 0 } ?: 0)) {
                        counted = true
                        val db = OniDb.get(this@PlaybackService).stats()
                        launch(Dispatchers.IO) { db.ensure(id); db.bumpPlay(id, System.currentTimeMillis()) }
                    }
                }
                last = now
            }
        }
    }

    private fun restore(player: ExoPlayer) = scope.launch {
        val state = withContext(Dispatchers.IO) { store.load() }
        if (state != null && state.uris.isNotEmpty() && player.mediaItemCount == 0) {
            val tracks = withContext(Dispatchers.IO) {
                state.uris.chunked(500).flatMap { OniDb.get(this@PlaybackService).tracks().byUris(it) }.associateBy { it.uri }
            }
            val items = state.uris.mapNotNull { tracks[it]?.toMediaItem() }
            if (items.isNotEmpty()) {
                val current = state.uris.getOrNull(state.index)
                val index = items.indexOfFirst { it.mediaId == current }
                player.setMediaItems(items, index.coerceAtLeast(0), if (index >= 0) state.positionMs else 0)
                player.prepare()
            }
            player.shuffleModeEnabled = state.shuffle
            player.repeatMode = state.repeat
        } else if (state != null && player.mediaItemCount == 0) {
            player.shuffleModeEnabled = state.shuffle
            player.repeatMode = state.repeat
        }
        restored = true
    }

    /** The queue's URIs, rebuilt only when the timeline changes: the 3 s save tick must not walk a long queue on the main thread. */
    private var queueUris: List<String>? = null

    private fun snapshot(): QueueState? {
        val p = session?.player ?: return null
        val uris = queueUris ?: (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }.also { queueUris = it }
        return QueueState(uris, p.currentMediaItemIndex.coerceAtLeast(0), p.currentPosition.coerceAtLeast(0), p.shuffleModeEnabled, p.repeatMode)
    }

    private fun save() {
        if (!restored) return
        val s = snapshot() ?: return
        scope.launch(Dispatchers.IO) { store.save(s) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            if (restored) snapshot()?.let { store.save(it) }
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (restored) snapshot()?.let { runCatching { store.save(it) } }
        scope.cancel()
        EqEngine.release()
        VisualizerEngine.stop()
        AudioSession.id.value = 0
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

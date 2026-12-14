package com.oni3xe.oniplayer.playback

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

/**
 * Debug and profile builds only (BuildConfig.FRAME_LOG): logs what a stutter is made of, under the tag "OniPlay" (adb logcat -s OniPlay).
 * - the track's format and the decoder that was picked and how long it took to start,
 * - audio underruns (the output ran dry), with the buffer size and time since the last feed,
 * - time from BUFFERING to READY after a start or a seek,
 * - main-thread stalls while playing: the player's application looper is the main thread, so a stall
 *   there delays play, seek and every player callback.
 * One line per event, nothing is stored.
 */
@OptIn(UnstableApi::class)
object PlaybackDiag {
    const val TAG = "OniPlay"
    private const val TICK_MS = 100L
    private const val STALL_MS = 60L

    fun attach(player: ExoPlayer) {
        val main = Handler(Looper.getMainLooper())
        var bufferingSince = 0L
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                Log.i(TAG, "format mime=${format.sampleMimeType} sr=${format.sampleRate} ch=${format.channelCount} pcm=${format.pcmEncoding} kbps=${format.averageBitrate / 1000}")
            }

            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                Log.i(TAG, "decoder $decoderName init=${initializationDurationMs}ms")
            }

            override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                Log.w(TAG, "UNDERRUN buffer=${bufferSizeMs}ms lastFeed=${elapsedSinceLastFeedMs}ms pos=${eventTime.currentPlaybackPositionMs}ms")
            }

            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
                val now = SystemClock.elapsedRealtime()
                if (state == Player.STATE_BUFFERING) bufferingSince = now
                if (state == Player.STATE_READY && bufferingSince != 0L) {
                    Log.i(TAG, "ready after ${now - bufferingSince}ms")
                    bufferingSince = 0L
                }
            }
        })
        var due = SystemClock.uptimeMillis() + TICK_MS
        lateinit var tick: Runnable
        tick = Runnable {
            val late = SystemClock.uptimeMillis() - due
            if (late > STALL_MS && player.isPlaying) Log.w(TAG, "MAIN STALL ${late}ms while playing")
            due = SystemClock.uptimeMillis() + TICK_MS
            main.postDelayed(tick, TICK_MS)
        }
        main.postDelayed(tick, TICK_MS)
    }
}

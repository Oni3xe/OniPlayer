package com.oni3xe.oniplayer.ui

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics

/**
 * Debug and profile builds only (BuildConfig.FRAME_LOG): logs slow UI frames under the tag "OniUI" (adb logcat -s OniUI OniPlay), with the phase that
 * took the time, and the last tab switch, so a freeze on a tab change shows which phase it is:
 *   OniUI slow frame 212ms (delay 0 input 0 anim 3 layout 180 draw 14 sync 6 gpu 9) after TAB NOW 40ms ago
 * "layout" includes composition work done in the measure pass; a long "delay" or "anim" is the main thread busy
 * before the frame started. Nothing is stored; the listener runs on its own thread.
 */
object UiDiag {
    const val TAG = "OniUI"
    private const val SLOW_MS = 32L

    @Volatile private var mark = ""
    @Volatile private var markAt = 0L

    /** Notes a user action (a tab tap or swipe) so the next slow frames can say what they followed. */
    fun mark(what: String) {
        mark = what
        markAt = SystemClock.uptimeMillis()
        Log.i(TAG, what)
    }

    fun attach(activity: Activity) {
        val thread = HandlerThread("OniUiDiag").apply { start() }
        activity.window.addOnFrameMetricsAvailableListener({ _, m, _ ->
            val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000
            if (total < SLOW_MS) return@addOnFrameMetricsAvailableListener
            fun ms(id: Int) = m.getMetric(id) / 1_000_000
            val since = SystemClock.uptimeMillis() - markAt
            val after = if (mark.isNotEmpty() && since < 2_000) " after $mark ${since}ms ago" else ""
            Log.w(
                TAG,
                "slow frame ${total}ms (delay ${ms(FrameMetrics.UNKNOWN_DELAY_DURATION)} input ${ms(FrameMetrics.INPUT_HANDLING_DURATION)} " +
                    "anim ${ms(FrameMetrics.ANIMATION_DURATION)} layout ${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} draw ${ms(FrameMetrics.DRAW_DURATION)} " +
                    "sync ${ms(FrameMetrics.SYNC_DURATION)} gpu ${ms(FrameMetrics.COMMAND_ISSUE_DURATION) + ms(FrameMetrics.SWAP_BUFFERS_DURATION)})$after",
            )
        }, Handler(thread.looper))
    }
}

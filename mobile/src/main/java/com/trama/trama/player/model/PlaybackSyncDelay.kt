package com.trama.trama.player.model

import android.content.Context
import com.trama.trama.R

object PlaybackSyncDelay {

    const val MIN_MS = -10_000L
    const val MAX_MS = 10_000L
    const val STEP_MS = 50L
    const val SEEK_BAR_MAX = ((MAX_MS - MIN_MS) / STEP_MS).toInt()

    fun coerceDelayMs(valueMs: Long): Long =
        valueMs.coerceIn(MIN_MS, MAX_MS)

    fun progressFromDelayMs(delayMs: Long): Int {
        val clamped = coerceDelayMs(delayMs)
        return ((clamped - MIN_MS) / STEP_MS).toInt().coerceIn(0, SEEK_BAR_MAX)
    }

    fun delayMsFromProgress(progress: Int): Long {
        val clampedProgress = progress.coerceIn(0, SEEK_BAR_MAX)
        return MIN_MS + clampedProgress * STEP_MS
    }

    fun stepDelayMs(currentMs: Long, deltaSteps: Int): Long =
        coerceDelayMs(currentMs + deltaSteps * STEP_MS)

    fun formatDelay(context: Context, delayMs: Long): String {
        val clamped = coerceDelayMs(delayMs)
        if (clamped == 0L) {
            return context.getString(R.string.player_sync_delay_zero)
        }
        val seconds = clamped / 1000.0
        return if (kotlin.math.abs(seconds) >= 1.0) {
            context.getString(R.string.player_sync_delay_seconds, seconds)
        } else {
            context.getString(R.string.player_sync_delay_millis, clamped)
        }
    }
}

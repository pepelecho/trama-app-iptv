package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.PlaybackPlatformDefaults

object LiveReconnectAttemptsOptions {

    val ATTEMPTS: List<Int> = listOf(1, 2, 3, 5, 8, 10)

    fun labels(context: Context): List<String> = ATTEMPTS.map { count ->
        context.resources.getQuantityString(R.plurals.playback_retry_attempts_option, count, count)
    }

    fun indexOf(attempts: Int): Int {
        val index = ATTEMPTS.indexOf(attempts)
        return if (index >= 0) index else ATTEMPTS.indexOf(PlaybackPlatformDefaults.DEFAULT_RETRY_ATTEMPTS)
    }

    fun attemptsAt(index: Int): Int =
        ATTEMPTS.getOrElse(index) { PlaybackPlatformDefaults.DEFAULT_RETRY_ATTEMPTS }
}

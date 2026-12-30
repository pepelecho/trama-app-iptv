package com.trama.trama.player.controller

import android.os.Handler
import android.os.Looper

class ReconnectController(
    private val maxAttemptsProvider: () -> Int,
    private val delaysMs: LongArray = longArrayOf(500, 1_000, 2_000, 5_000, 10_000),
    private val onNotify: (attempt: Int, maxAttempts: Int) -> Unit,
    private val onRetry: () -> Unit,
    private val onGiveUp: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var attempt = 0
    private var cancelled = false
    private var pendingRetry: Runnable? = null
    private var isRetryInProgress = false

    fun onPlaybackError() {
        if (cancelled) return
        val maxAttempts = maxAttemptsProvider().coerceAtLeast(0)
        if (maxAttempts <= 0) {
            onGiveUp()
            return
        }
        if (attempt >= maxAttempts) {
            onGiveUp()
            return
        }
        val delay = delaysMs.getOrElse(attempt) { delaysMs.last() }
        attempt++
        onNotify(attempt, maxAttempts)
        cancelPending()
        pendingRetry = Runnable {
            pendingRetry = null
            isRetryInProgress = true
            if (!cancelled) onRetry()
        }
        handler.postDelayed(pendingRetry!!, delay)
    }

    fun onPlaybackSuccess() {
        attempt = 0
        isRetryInProgress = false
        cancelPending()
    }

    fun reset() {
        if (isRetryInProgress) {
            // Si ya está intentando reconectar, no resetear — dejar que termine el reintento
            return
        }
        attempt = 0
        isRetryInProgress = false
        cancelPending()
        cancelled = false
    }

    fun cancel() {
        cancelled = true
        isRetryInProgress = false
        cancelPending()
    }

    private fun cancelPending() {
        pendingRetry?.let { handler.removeCallbacks(it) }
        pendingRetry = null
    }
}

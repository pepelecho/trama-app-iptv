package com.trama.trama.ui.common

import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Muestra un contenedor de carga solo si la operación supera [showDelayMs],
 * evitando parpadeos en cargas rápidas desde caché.
 */
class DelayedLoadingIndicator(
    private val container: View,
    private val showDelayMs: Long = DEFAULT_SHOW_DELAY_MS
) {

    private var activeRequests = 0
    private var revealJob: Job? = null
    private var scope: CoroutineScope? = null

    fun attach(scope: CoroutineScope) {
        this.scope = scope
    }

    fun show(scope: CoroutineScope? = null) {
        scope?.let { attach(it) }
        activeRequests++
        if (activeRequests == 1) {
            scheduleReveal()
        }
    }

    fun hide() {
        if (activeRequests <= 0) return
        activeRequests--
        if (activeRequests == 0) {
            revealJob?.cancel()
            revealJob = null
            container.visibility = View.GONE
        }
    }

    fun cancel() {
        activeRequests = 0
        revealJob?.cancel()
        revealJob = null
        container.visibility = View.GONE
    }

    private fun scheduleReveal() {
        val coroutineScope = scope ?: return
        revealJob?.cancel()
        revealJob = coroutineScope.launch {
            delay(showDelayMs)
            if (activeRequests > 0) {
                container.visibility = View.VISIBLE
            }
        }
    }

    companion object {
        const val DEFAULT_SHOW_DELAY_MS = 450L
    }
}

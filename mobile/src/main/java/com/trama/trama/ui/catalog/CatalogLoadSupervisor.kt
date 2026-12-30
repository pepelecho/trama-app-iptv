package com.trama.trama.ui.catalog

import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Invalidates in-flight catalog IO when the user navigates away so overlapping
 * Home / Movies / Series loads do not exhaust heap together.
 */
object CatalogLoadSupervisor {

    private val generation = AtomicInteger(0)
    @Volatile
    private var onCancelListener: (() -> Unit)? = null

    fun setOnCancelListener(listener: () -> Unit) {
        onCancelListener = listener
    }

    fun captureToken(): Int = generation.get()

    fun cancelAll() {
        generation.incrementAndGet()
        onCancelListener?.invoke()
    }

    fun ensureActive(token: Int) {
        if (token != generation.get()) {
            throw CancellationException("Catalog load superseded by navigation")
        }
    }
}

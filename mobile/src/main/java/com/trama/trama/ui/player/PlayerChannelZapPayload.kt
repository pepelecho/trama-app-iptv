package com.trama.trama.ui.player

import com.trama.trama.ui.player.model.PlayerChannelItem
import java.util.concurrent.atomic.AtomicLong

/**
 * Evita [android.os.TransactionTooLargeException] al abrir [PlayerActivity]:
 * la lista de zapping no viaja en el Intent (límite ~1 MB del Binder).
 */
object PlayerChannelZapPayload {

    private val nextId = AtomicLong(1L)
    private val cache = mutableMapOf<Long, List<PlayerChannelItem>>()

    fun store(channels: List<PlayerChannelItem>): Long {
        if (channels.isEmpty()) return -1L
        val id = nextId.getAndIncrement()
        synchronized(cache) {
            cache[id] = channels
            trimStaleEntries()
        }
        return id
    }

    fun get(id: Long): List<PlayerChannelItem>? {
        if (id < 0L) return null
        synchronized(cache) {
            return cache[id]
        }
    }

    fun remove(id: Long) {
        if (id < 0L) return
        synchronized(cache) {
            cache.remove(id)
        }
    }

    private fun trimStaleEntries() {
        if (cache.size <= MAX_CACHED_PAYLOADS) return
        val dropCount = cache.size - MAX_CACHED_PAYLOADS
        cache.keys.sorted().take(dropCount).forEach { cache.remove(it) }
    }

    private const val MAX_CACHED_PAYLOADS = 4
}

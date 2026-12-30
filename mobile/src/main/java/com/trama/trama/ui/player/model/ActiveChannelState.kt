package com.trama.trama.ui.player.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fuente única de verdad del canal en directo ACTIVO (el último que arrancó el reproductor).
 *
 * Lo escribe un solo sitio: [com.trama.trama.data.local.LastPlayedChannelStore.save], que a su vez
 * lo llama el reproductor cada vez que arranca un canal en directo, venga de donde venga (Inicio,
 * Deportes, Guía, panel lateral...). Al arrancar el proceso se siembra con el último canal
 * persistido. Todas las pantallas que quieran marcar "el canal que suena" leen de aquí.
 */
object ActiveChannelState {

    private val _channel = MutableStateFlow<PlayerChannelItem?>(null)
    val channel: StateFlow<PlayerChannelItem?> = _channel.asStateFlow()

    fun set(channel: PlayerChannelItem?) {
        _channel.value = channel
    }

    /**
     * Grupo de la guía (id de `TvGuideCategory`) desde el que se ve el canal activo; null o
     * "Todos los canales" si no hay uno concreto. Lo fija el reproductor; la Guía TV abre en él.
     */
    @Volatile
    var guideCategoryId: String? = null
        private set

    fun setGuideCategory(categoryId: String?) {
        guideCategoryId = categoryId?.takeIf { it.isNotBlank() }
    }

    /** Siembra solo si todavía no hay canal activo (no pisa uno ya reproducido en esta sesión). */
    fun seedIfEmpty(channel: PlayerChannelItem?) {
        if (channel != null && _channel.value == null) _channel.value = channel
    }

    /** ¿Es [channelId] / [streamUrl] el canal activo? Compara primero por id y, si falta, por URL. */
    fun isActive(channelId: String?, streamUrl: String?): Boolean {
        val active = _channel.value ?: return false
        if (!channelId.isNullOrBlank() && active.channelId.isNotBlank()) {
            return channelId == active.channelId
        }
        return !streamUrl.isNullOrBlank() && streamUrl == active.streamUrl
    }
}

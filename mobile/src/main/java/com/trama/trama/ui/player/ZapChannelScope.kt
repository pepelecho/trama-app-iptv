package com.trama.trama.ui.player

enum class ZapChannelScope {
    /** Todos los canales de la guía (zapping global). */
    ALL_CHANNELS,

    /** Solo la lista explícita pasada al reproductor (p. ej. carrusel de inicio). */
    PROVIDED_LIST;

    companion object {
        fun fromName(value: String?): ZapChannelScope =
            entries.firstOrNull { it.name == value } ?: ALL_CHANNELS
    }
}

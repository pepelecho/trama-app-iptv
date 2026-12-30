package com.trama.trama.data.local.model

/**
 * Qué abre la guía de TV al pulsar OK dos veces sobre un programa: menú de grabación (por
 * defecto), menú de opciones del canal o nada.
 */
enum class GuideDoubleClickAction(val storageValue: String) {
    RECORDING("recording"),
    CHANNEL_OPTIONS("channel_options"),
    NONE("none");

    companion object {
        val DEFAULT = RECORDING

        fun fromStorage(value: String?): GuideDoubleClickAction =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

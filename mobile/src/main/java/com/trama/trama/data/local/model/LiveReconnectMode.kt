package com.trama.trama.data.local.model

enum class LiveReconnectMode(val storageValue: String) {
    OFF("off"),
    LIGHT("light"),
    NORMAL("normal"),
    AGGRESSIVE("aggressive");

    companion object {
        val DEFAULT = NORMAL

        fun fromStorage(value: String?): LiveReconnectMode =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

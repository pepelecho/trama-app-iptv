package com.trama.trama.data.local.model

enum class AudioDecoderMode(val storageValue: String) {
    AUTO("auto"),
    HARDWARE("hardware"),
    SOFTWARE("software");

    companion object {
        val DEFAULT = SOFTWARE

        fun fromStorage(value: String?): AudioDecoderMode =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

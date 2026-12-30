package com.trama.trama.data.local.model

enum class NetworkTimeoutMode(val storageValue: String) {
    FAST("fast"),
    NORMAL("normal"),
    PATIENT("patient");

    companion object {
        val DEFAULT = FAST

        fun fromStorage(value: String?): NetworkTimeoutMode =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

package com.trama.trama.data.local.model

enum class PlaybackBufferMode(val storageValue: String) {
    NONE("none"),
    SMALL("small"),
    MEDIUM("medium"),
    LARGE("large"),
    VERY_LARGE("very_large");

    companion object {
        val DEFAULT = MEDIUM

        fun fromStorage(value: String?): PlaybackBufferMode =
            when (val normalized = value?.trim()?.lowercase()) {
                "instant" -> SMALL
                "small" -> SMALL
                "balanced", "medium" -> MEDIUM
                "stable", "large" -> LARGE
                "very_large" -> VERY_LARGE
                else -> entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
            }
    }
}

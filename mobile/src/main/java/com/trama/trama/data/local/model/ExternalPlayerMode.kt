package com.trama.trama.data.local.model

enum class ExternalPlayerMode(val storageValue: String) {
    YES("yes"),
    NO("no"),
    VOD_ONLY("vod_only"),
    TV_ONLY("tv_only");

    companion object {
        val DEFAULT = NO

        fun fromStorage(value: String?): ExternalPlayerMode =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT

        fun shouldUseExternal(mode: ExternalPlayerMode, isLive: Boolean): Boolean = when (mode) {
            YES -> true
            NO -> false
            VOD_ONLY -> !isLive
            TV_ONLY -> isLive
        }
    }
}

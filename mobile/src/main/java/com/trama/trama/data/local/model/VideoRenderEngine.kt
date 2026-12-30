package com.trama.trama.data.local.model

enum class VideoRenderEngine(val storageValue: String) {
    SURFACE_VIEW("surface_view"),
    TEXTURE_VIEW("texture_view");

    companion object {
        val DEFAULT = SURFACE_VIEW

        fun fromStorage(value: String?): VideoRenderEngine =
            when (val normalized = value?.trim()?.lowercase()) {
                null -> DEFAULT
                else -> entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
            }
    }
}

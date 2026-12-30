package com.trama.trama.data.local.model

enum class PlaybackAspectPreference(val storageValue: String) {
    ORIGINAL("original"),
    FIT_16_9("16_9"),
    FIT_4_3("4_3"),
    FILL("fill"),
    ZOOM("zoom"),
    STRETCH("stretch"),
    CROP("crop");

    companion object {
        // 16:9 es el formato de la inmensa mayoría de canales; forzarlo por defecto evita
        // barras negras en los que no reportan bien su aspecto nativo. El usuario sigue
        // pudiendo volver a "Original" desde el menú de Aspecto del reproductor.
        val DEFAULT = FIT_16_9

        // VOD (películas, series, grabaciones): proporción real del archivo, sin deformar.
        val VOD_DEFAULT = ORIGINAL

        fun fromStorage(value: String?): PlaybackAspectPreference =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

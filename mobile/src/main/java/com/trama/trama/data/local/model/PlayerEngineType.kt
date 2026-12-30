package com.trama.trama.data.local.model

/**
 * Motor de reproducción seleccionado por el usuario (persistido en `AppConfig.playerEngineType`).
 *
 * - [LIBVLC]: implementación LibVLC existente (paquete `player.vlc`). Motor alternativo seleccionable.
 * - [MEDIA3]: motor Media3 + FFmpeg (paquete `player.iptv`), independiente de LibVLC.
 *
 * Los dos motores son independientes: no se combinan ni hay fallback automático entre ellos.
 *
 * V-6: [MEDIA3] es el motor **por defecto** para instalaciones nuevas / cuando no hay configuración
 * previa. Los usuarios existentes tienen el valor persistido «ffmpeg» (heredado del selector antiguo)
 * y [fromStorage] lo mantiene en [LIBVLC] — NO se migran automáticamente a Media3.
 */
enum class PlayerEngineType(val storageValue: String) {
    /** El valor almacenado «ffmpeg» es el perfil heredado del antiguo selector (ahora fijo). */
    LIBVLC("ffmpeg"),

    /** Motor Media3 + FFmpeg. Valor por defecto en instalaciones nuevas (V-6). */
    MEDIA3("media3");

    companion object {
        /** Valor cuando NO existe configuración previa (instalación nueva). */
        val DEFAULT = MEDIA3

        fun fromStorage(value: String?): PlayerEngineType =
            when (val normalized = value?.trim()?.lowercase()) {
                null -> DEFAULT
                // Valores heredados de selectores antiguos: todos apuntan a LibVLC (usuario existente).
                "ffmpeg", "libvlc", "auto" -> LIBVLC
                else -> entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
            }
    }
}

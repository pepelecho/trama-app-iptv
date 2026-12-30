package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlayerEngineType

/**
 * Opciones del selector "Motor de reproducción" (Ajustes → Reproducción), compartido por la UI
 * móvil ([PlaybackSettingsFragment]) y la de TV ([com.trama.trama.ui.androidtv.options.TvOptionsPlaybackSection]).
 *
 * V-6: Media3 es el motor por defecto en las dos plataformas ([PlaybackPlatformDefaults]) y aparece
 * el primero en el selector; LibVLC es el motor alternativo, independiente. No hay fallback automático
 * entre ambos: la elección la hace el usuario aquí y [com.trama.trama.player.core.PlayerEngineFactory]
 * la aplica al abrir el reproductor.
 */
object PlayerEngineOptions {

    /** Orden del selector (V-6): Media3 primero, LibVLC después. */
    val MODES: List<PlayerEngineType> = listOf(
        PlayerEngineType.MEDIA3,
        PlayerEngineType.LIBVLC
    )

    private val DEFAULT_MODE: PlayerEngineType
        get() = PlaybackPlatformDefaults.MOBILE.playerEngineType

    fun labels(context: Context): List<String> = MODES.map { mode ->
        val label = when (mode) {
            PlayerEngineType.LIBVLC -> context.getString(R.string.playback_engine_libvlc)
            PlayerEngineType.MEDIA3 -> context.getString(R.string.playback_engine_media3)
        }
        if (mode == DEFAULT_MODE) {
            context.getString(R.string.settings_option_default_format, label)
        } else {
            label
        }
    }

    fun indexOf(mode: PlayerEngineType): Int {
        val index = MODES.indexOf(mode)
        return if (index >= 0) index else MODES.indexOf(DEFAULT_MODE)
    }

    fun modeAt(index: Int): PlayerEngineType =
        MODES.getOrElse(index) { DEFAULT_MODE }
}

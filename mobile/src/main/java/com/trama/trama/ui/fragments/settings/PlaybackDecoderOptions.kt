package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.VideoDecoderMode

/**
 * Opciones del selector "Modo de decodificación" (Ajustes → Reproducción), compartido por móvil
 * ([PlaybackSettingsFragment]) y TV ([com.trama.trama.ui.androidtv.options.TvOptionsPlaybackSection]).
 *
 * Las **tres** opciones (Automático / Hardware / Software) están disponibles en **ambas plataformas**
 * y para **ambos motores** (Media3 y LibVLC). Motor y modo de decodificación son dimensiones
 * independientes. La resolución de cada combinación a un decoder real la hace
 * [com.trama.trama.player.core.EngineDecodePolicy]; en particular, en **TV** `Media3 + Software`
 * usa el decoder software propio de Media3 (`c2.android.*`), no nuestro `FfmpegVideoRenderer`.
 */
object PlaybackDecoderOptions {

    /**
     * Orden según la plataforma (solo cambia cuál va primero / marcado como predeterminado):
     * - Móvil: Software (Predeterminado) → Hardware → Automático
     * - TV: Hardware (Predeterminado) → Software → Automático
     */
    fun modes(
        defaultMode: VideoDecoderMode = PlaybackPlatformDefaults.MOBILE.videoDecoderMode,
    ): List<VideoDecoderMode> =
        if (defaultMode == VideoDecoderMode.HARDWARE) {
            listOf(VideoDecoderMode.HARDWARE, VideoDecoderMode.SOFTWARE, VideoDecoderMode.AUTO)
        } else {
            listOf(VideoDecoderMode.SOFTWARE, VideoDecoderMode.HARDWARE, VideoDecoderMode.AUTO)
        }

    fun labels(
        context: Context,
        defaultMode: VideoDecoderMode = PlaybackPlatformDefaults.MOBILE.videoDecoderMode,
    ): List<String> = modes(defaultMode).map { mode ->
        val label = when (mode) {
            VideoDecoderMode.AUTO -> context.getString(R.string.playback_decoder_auto)
            VideoDecoderMode.SOFTWARE -> context.getString(R.string.playback_decoder_software)
            VideoDecoderMode.HARDWARE -> context.getString(R.string.playback_decoder_hardware)
        }
        if (mode == defaultMode) {
            context.getString(R.string.settings_option_default_format, label)
        } else {
            label
        }
    }

    fun indexOf(
        mode: VideoDecoderMode,
        defaultMode: VideoDecoderMode = PlaybackPlatformDefaults.MOBILE.videoDecoderMode,
    ): Int {
        val ordered = modes(defaultMode)
        val index = ordered.indexOf(mode)
        return if (index >= 0) index else ordered.indexOf(defaultMode).coerceAtLeast(0)
    }

    fun modeAt(
        index: Int,
        defaultMode: VideoDecoderMode = PlaybackPlatformDefaults.MOBILE.videoDecoderMode,
    ): VideoDecoderMode = modes(defaultMode).getOrElse(index) { defaultMode }
}

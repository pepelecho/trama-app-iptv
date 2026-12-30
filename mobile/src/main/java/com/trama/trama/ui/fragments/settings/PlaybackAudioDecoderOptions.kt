package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults

object PlaybackAudioDecoderOptions {

    /**
     * Orden de opciones según plataforma:
     * - Móvil: Software (Predeterminado) → Hardware → Automático
     * - TV: Hardware (Predeterminado) → Software → Automático
     */
    fun modes(
        defaultMode: AudioDecoderMode = PlaybackPlatformDefaults.MOBILE.audioDecoderMode
    ): List<AudioDecoderMode> = when (defaultMode) {
        AudioDecoderMode.HARDWARE -> listOf(
            AudioDecoderMode.HARDWARE,
            AudioDecoderMode.SOFTWARE,
            AudioDecoderMode.AUTO
        )
        else -> listOf(
            AudioDecoderMode.SOFTWARE,
            AudioDecoderMode.HARDWARE,
            AudioDecoderMode.AUTO
        )
    }

    fun labels(
        context: Context,
        defaultMode: AudioDecoderMode = PlaybackPlatformDefaults.MOBILE.audioDecoderMode
    ): List<String> = modes(defaultMode).map { mode ->
        val label = when (mode) {
            AudioDecoderMode.AUTO ->
                context.getString(R.string.playback_audio_decoder_auto)

            AudioDecoderMode.HARDWARE ->
                context.getString(R.string.playback_audio_decoder_hardware)

            AudioDecoderMode.SOFTWARE ->
                context.getString(R.string.playback_audio_decoder_software)
        }
        if (mode == defaultMode) {
            context.getString(R.string.settings_option_default_format, label)
        } else {
            label
        }
    }

    fun indexOf(
        mode: AudioDecoderMode,
        defaultMode: AudioDecoderMode = PlaybackPlatformDefaults.MOBILE.audioDecoderMode
    ): Int {
        val ordered = modes(defaultMode)
        val index = ordered.indexOf(mode)
        return if (index >= 0) index else ordered.indexOf(defaultMode)
    }

    fun modeAt(
        index: Int,
        defaultMode: AudioDecoderMode = PlaybackPlatformDefaults.MOBILE.audioDecoderMode
    ): AudioDecoderMode =
        modes(defaultMode).getOrElse(index) { defaultMode }
}

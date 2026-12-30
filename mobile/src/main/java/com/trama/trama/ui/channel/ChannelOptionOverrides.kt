package com.trama.trama.ui.channel

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode

/**
 * Etiquetas cortas para los controles segmentados de "Opciones de canal": la primera opción
 * siempre significa "sin override, seguir el ajuste general" en vez de un modo concreto.
 */
object ChannelDecoderOverrideOptions {

    fun labels(context: Context): List<String> = listOf(
        context.getString(R.string.channel_options_option_auto),
        context.getString(R.string.playback_decoder_hardware),
        context.getString(R.string.playback_decoder_software)
    )

    fun indexOf(override: VideoDecoderMode?): Int = when (override) {
        VideoDecoderMode.HARDWARE -> 1
        VideoDecoderMode.SOFTWARE -> 2
        else -> 0
    }

    fun valueAt(index: Int): VideoDecoderMode? = when (index) {
        1 -> VideoDecoderMode.HARDWARE
        2 -> VideoDecoderMode.SOFTWARE
        else -> null
    }
}

object ChannelAudioDecoderOverrideOptions {

    fun labels(context: Context): List<String> = listOf(
        context.getString(R.string.channel_options_option_auto),
        context.getString(R.string.playback_audio_decoder_hardware),
        context.getString(R.string.playback_audio_decoder_software)
    )

    fun indexOf(override: AudioDecoderMode?): Int = when (override) {
        AudioDecoderMode.HARDWARE -> 1
        AudioDecoderMode.SOFTWARE -> 2
        else -> 0
    }

    fun valueAt(index: Int): AudioDecoderMode? = when (index) {
        1 -> AudioDecoderMode.HARDWARE
        2 -> AudioDecoderMode.SOFTWARE
        else -> null
    }
}

/** `null` = Automático (ajuste general), `true` = Sí, `false` = No. */
object ChannelExternalPlayerOverrideOptions {

    fun labels(context: Context): List<String> = listOf(
        context.getString(R.string.channel_options_option_auto),
        context.getString(R.string.channel_options_option_yes),
        context.getString(R.string.channel_options_option_no)
    )

    fun indexOf(override: Boolean?): Int = when (override) {
        true -> 1
        false -> 2
        null -> 0
    }

    fun valueAt(index: Int): Boolean? = when (index) {
        1 -> true
        2 -> false
        else -> null
    }
}

/**
 * Motor de reproducción (Media3/LibVLC) POR CANAL: `null` = Automático, sigue el motor general de
 * Reproducción. Solo se aplica al empezar una sesión nueva para ese canal ([PlayerManager.create])
 * -- ver el comentario de [com.trama.trama.data.local.ChannelOptionsStore.getPlayerEngineOverride].
 */
object ChannelPlayerEngineOverrideOptions {

    private val MODES = listOf(null, PlayerEngineType.MEDIA3, PlayerEngineType.LIBVLC)

    fun labels(context: Context): List<String> = listOf(
        context.getString(R.string.channel_options_option_auto),
        context.getString(R.string.playback_engine_media3),
        context.getString(R.string.playback_engine_libvlc)
    )

    fun indexOf(override: PlayerEngineType?): Int = MODES.indexOf(override).coerceAtLeast(0)

    fun valueAt(index: Int): PlayerEngineType? = MODES.getOrNull(index)
}

object ChannelEpgOffsetOptions {

    val MINUTES: List<Int> = listOf(-120, -90, -60, -45, -30, -15, -10, -5, 0, 5, 10, 15, 30, 45, 60, 90, 120)

    fun label(context: Context, minutes: Int): String = if (minutes == 0) {
        context.getString(R.string.channel_options_epg_offset_none)
    } else {
        context.getString(R.string.channel_options_epg_offset_format, minutes)
    }

    fun indexOf(minutes: Int): Int {
        val index = MINUTES.indexOf(minutes)
        return if (index >= 0) index else MINUTES.indexOf(0)
    }

    fun minutesAt(index: Int): Int = MINUTES.getOrElse(index) { 0 }
}

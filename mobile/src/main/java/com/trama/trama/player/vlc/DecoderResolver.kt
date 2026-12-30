package com.trama.trama.player.vlc

import com.trama.trama.data.local.ChannelDecoderStore
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.VideoDecoderMode

object DecoderResolver {

    fun useSoftwareDecoder(
        url: String,
        channelOptionsKey: String,
        globalMode: VideoDecoderMode,
        channelDecoderStore: ChannelDecoderStore,
        channelOptionsStore: ChannelOptionsStore
    ): Boolean {
        // Un override manual por canal (Opciones de canal) gana siempre al ajuste general,
        // incluida la memoria de fallback automático de ChannelDecoderStore.
        channelOptionsStore.getVideoDecoderOverride(channelOptionsKey)?.let { override ->
            return override == VideoDecoderMode.SOFTWARE
        }
        return when (globalMode) {
            VideoDecoderMode.SOFTWARE -> true
            VideoDecoderMode.HARDWARE -> false
            VideoDecoderMode.AUTO -> {
                val channelKey = ChannelKeys.fromUrl(url)
                channelDecoderStore.requiresSoftware(channelKey)
            }
        }
    }

    fun useSoftwareAudioDecoder(
        url: String,
        channelOptionsKey: String,
        globalMode: AudioDecoderMode,
        channelDecoderStore: ChannelDecoderStore,
        channelOptionsStore: ChannelOptionsStore
    ): Boolean {
        channelOptionsStore.getAudioDecoderOverride(channelOptionsKey)?.let { override ->
            return override == AudioDecoderMode.SOFTWARE
        }
        return when (globalMode) {
            AudioDecoderMode.SOFTWARE -> true
            AudioDecoderMode.HARDWARE -> false
            AudioDecoderMode.AUTO -> {
                val channelKey = ChannelKeys.fromUrl(url)
                channelDecoderStore.requiresSoftwareAudio(channelKey)
            }
        }
    }

    fun allowsAutoFallback(globalMode: VideoDecoderMode): Boolean =
        globalMode == VideoDecoderMode.AUTO

    fun allowsAudioAutoFallback(globalMode: AudioDecoderMode): Boolean =
        globalMode == AudioDecoderMode.AUTO
}

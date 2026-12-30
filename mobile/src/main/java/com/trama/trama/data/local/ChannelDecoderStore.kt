package com.trama.trama.data.local

import android.content.Context
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.VideoDecoderMode
import androidx.core.content.edit

/**
 * Recuerda qué canales necesitan decodificación por software tras un fallback automático.
 */
class ChannelDecoderStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun requiresSoftware(channelKey: String): Boolean {
        if (channelKey.isBlank()) return false
        return prefs.getString(videoStorageKey(channelKey), null) == VideoDecoderMode.SOFTWARE.storageValue
    }

    fun markSoftware(channelKey: String) {
        if (channelKey.isBlank()) return
        prefs.edit {
            putString(
                videoStorageKey(channelKey),
                VideoDecoderMode.SOFTWARE.storageValue
            )
        }
    }

    fun requiresSoftwareAudio(channelKey: String): Boolean {
        if (channelKey.isBlank()) return false
        return prefs.getString(audioStorageKey(channelKey), null) == AudioDecoderMode.SOFTWARE.storageValue
    }

    fun markSoftwareAudio(channelKey: String) {
        if (channelKey.isBlank()) return
        prefs.edit {
            putString(
                audioStorageKey(channelKey),
                AudioDecoderMode.SOFTWARE.storageValue
            )
        }
    }

    private fun videoStorageKey(channelKey: String): String = "decoder_${channelKey.hashCode()}"

    private fun audioStorageKey(channelKey: String): String = "audio_decoder_${channelKey.hashCode()}"

    private companion object {
        private const val PREFS_NAME = "channel_decoder_cache"
    }
}

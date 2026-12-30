package com.trama.trama.data.local

import android.content.Context
import androidx.core.content.edit
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode

/**
 * Opciones editables por canal (decodificador, reproductor externo, desplazamiento de EPG),
 * indexadas por [channelId] (clave estable calculada por `ChannelOptionsKey`) — no por la clave
 * basada en URL que usan [ChannelDecoderStore]/[ChannelPlaybackPrefsStore].
 */
class ChannelOptionsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getVideoDecoderOverride(channelId: String): VideoDecoderMode? {
        if (channelId.isBlank()) return null
        return when (prefs.getString(videoDecoderKey(channelId), null)) {
            VideoDecoderMode.HARDWARE.storageValue -> VideoDecoderMode.HARDWARE
            VideoDecoderMode.SOFTWARE.storageValue -> VideoDecoderMode.SOFTWARE
            else -> null
        }
    }

    fun setVideoDecoderOverride(channelId: String, mode: VideoDecoderMode?) {
        if (channelId.isBlank()) return
        prefs.edit {
            if (mode == null) remove(videoDecoderKey(channelId)) else putString(videoDecoderKey(channelId), mode.storageValue)
        }
    }

    fun getAudioDecoderOverride(channelId: String): AudioDecoderMode? {
        if (channelId.isBlank()) return null
        return when (prefs.getString(audioDecoderKey(channelId), null)) {
            AudioDecoderMode.HARDWARE.storageValue -> AudioDecoderMode.HARDWARE
            AudioDecoderMode.SOFTWARE.storageValue -> AudioDecoderMode.SOFTWARE
            else -> null
        }
    }

    fun setAudioDecoderOverride(channelId: String, mode: AudioDecoderMode?) {
        if (channelId.isBlank()) return
        prefs.edit {
            if (mode == null) remove(audioDecoderKey(channelId)) else putString(audioDecoderKey(channelId), mode.storageValue)
        }
    }

    /** `null` = Automático (ajuste general), `true` = Sí (forzar externo), `false` = No (forzar interno). */
    fun getExternalPlayerOverride(channelId: String): Boolean? {
        if (channelId.isBlank()) return null
        if (!prefs.contains(externalPlayerKey(channelId))) return null
        return prefs.getBoolean(externalPlayerKey(channelId), false)
    }

    fun setExternalPlayerOverride(channelId: String, value: Boolean?) {
        if (channelId.isBlank()) return
        prefs.edit {
            if (value == null) remove(externalPlayerKey(channelId)) else putBoolean(externalPlayerKey(channelId), value)
        }
    }

    /** `null` = Automático (sigue el motor general, `AppConfig.playerEngineType`). Solo se
     *  resuelve al EMPEZAR una sesión de reproducción nueva de este canal ([PlayerManager.create]):
     *  los dos motores (LibVLC/Media3) son pipelines independientes, cambiar de canal en pleno
     *  zapeo NUNCA reconstruye el motor ya en marcha, tenga o no override el canal de destino. */
    fun getPlayerEngineOverride(channelId: String): PlayerEngineType? {
        if (channelId.isBlank()) return null
        return when (prefs.getString(playerEngineKey(channelId), null)) {
            PlayerEngineType.LIBVLC.storageValue -> PlayerEngineType.LIBVLC
            PlayerEngineType.MEDIA3.storageValue -> PlayerEngineType.MEDIA3
            else -> null
        }
    }

    fun setPlayerEngineOverride(channelId: String, type: PlayerEngineType?) {
        if (channelId.isBlank()) return
        prefs.edit {
            if (type == null) remove(playerEngineKey(channelId)) else putString(playerEngineKey(channelId), type.storageValue)
        }
    }

    fun getEpgOffsetMinutes(channelId: String): Int {
        if (channelId.isBlank()) return 0
        return prefs.getInt(epgOffsetKey(channelId), 0)
    }

    fun setEpgOffsetMinutes(channelId: String, minutes: Int) {
        if (channelId.isBlank()) return
        val coerced = minutes.coerceIn(MIN_EPG_OFFSET_MINUTES, MAX_EPG_OFFSET_MINUTES)
        prefs.edit {
            if (coerced == 0) remove(epgOffsetKey(channelId)) else putInt(epgOffsetKey(channelId), coerced)
        }
    }

    private fun videoDecoderKey(channelId: String): String = "video_decoder_${channelId.hashCode()}"

    private fun audioDecoderKey(channelId: String): String = "audio_decoder_${channelId.hashCode()}"

    private fun externalPlayerKey(channelId: String): String = "external_player_${channelId.hashCode()}"

    private fun playerEngineKey(channelId: String): String = "player_engine_${channelId.hashCode()}"

    private fun epgOffsetKey(channelId: String): String = "epg_offset_${channelId.hashCode()}"

    companion object {
        const val PREFS_NAME = "channel_options"
        const val MIN_EPG_OFFSET_MINUTES = -1440
        const val MAX_EPG_OFFSET_MINUTES = 1440
    }
}

package com.trama.trama.data.local

import android.content.Context
import com.trama.trama.player.model.PlaybackSyncDelay
import androidx.core.content.edit

/**
 * Preferencias de reproducción recordadas por canal (URL estable vía [com.trama.trama.player.vlc.ChannelKeys]).
 */
class ChannelPlaybackPrefsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSubtitleTrackId(channelKey: String): Int {
        if (channelKey.isBlank()) return SUBTITLE_TRACK_OFF
        return prefs.getInt(subtitleTrackKey(channelKey), SUBTITLE_TRACK_OFF)
    }

    fun setSubtitleTrackId(channelKey: String, trackId: Int) {
        if (channelKey.isBlank()) return
        prefs.edit { putInt(subtitleTrackKey(channelKey), trackId) }
    }

    fun getAudioDelayMs(channelKey: String): Long {
        if (channelKey.isBlank()) return 0L
        return PlaybackSyncDelay.coerceDelayMs(
            prefs.getLong(audioDelayKey(channelKey), 0L)
        )
    }

    fun setAudioDelayMs(channelKey: String, delayMs: Long) {
        if (channelKey.isBlank()) return
        prefs.edit {
            putLong(audioDelayKey(channelKey), PlaybackSyncDelay.coerceDelayMs(delayMs))
        }
    }

    fun getSubtitleDelayMs(channelKey: String): Long {
        if (channelKey.isBlank()) return 0L
        return PlaybackSyncDelay.coerceDelayMs(
            prefs.getLong(subtitleDelayKey(channelKey), 0L)
        )
    }

    fun setSubtitleDelayMs(channelKey: String, delayMs: Long) {
        if (channelKey.isBlank()) return
        prefs.edit {
            putLong(subtitleDelayKey(channelKey), PlaybackSyncDelay.coerceDelayMs(delayMs))
        }
    }

    private fun subtitleTrackKey(channelKey: String): String = "sub_track_${channelKey.hashCode()}"

    private fun audioDelayKey(channelKey: String): String = "audio_delay_${channelKey.hashCode()}"

    private fun subtitleDelayKey(channelKey: String): String = "sub_delay_${channelKey.hashCode()}"

    companion object {
        const val SUBTITLE_TRACK_OFF = -1
        const val PREFS_NAME = "channel_playback_prefs"
    }
}

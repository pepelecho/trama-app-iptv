package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults

object PlaybackBufferOptions {

    val MODES: List<PlaybackBufferMode> = listOf(
        PlaybackBufferMode.NONE,
        PlaybackBufferMode.SMALL,
        PlaybackBufferMode.MEDIUM,
        PlaybackBufferMode.LARGE,
        PlaybackBufferMode.VERY_LARGE
    )

    private val DEFAULT_MODE: PlaybackBufferMode
        get() = PlaybackPlatformDefaults.MOBILE.playbackBufferMode

    fun labels(context: Context): List<String> = MODES.map { mode ->
        val label = when (mode) {
            PlaybackBufferMode.NONE ->
                context.getString(R.string.playback_buffer_none)
            PlaybackBufferMode.SMALL ->
                context.getString(R.string.playback_buffer_small)
            PlaybackBufferMode.MEDIUM ->
                context.getString(R.string.playback_buffer_medium)
            PlaybackBufferMode.LARGE ->
                context.getString(R.string.playback_buffer_large)
            PlaybackBufferMode.VERY_LARGE ->
                context.getString(R.string.playback_buffer_very_large)
        }
        if (mode == DEFAULT_MODE) {
            context.getString(R.string.settings_option_default_format, label)
        } else {
            label
        }
    }

    fun indexOf(mode: PlaybackBufferMode): Int {
        val index = MODES.indexOf(mode)
        return if (index >= 0) index else MODES.indexOf(PlaybackPlatformDefaults.MOBILE.playbackBufferMode)
    }

    fun modeAt(index: Int): PlaybackBufferMode =
        MODES.getOrElse(index) { PlaybackPlatformDefaults.MOBILE.playbackBufferMode }
}

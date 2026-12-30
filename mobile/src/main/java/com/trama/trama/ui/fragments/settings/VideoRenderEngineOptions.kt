package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.VideoRenderEngine

object VideoRenderEngineOptions {

    val MODES: List<VideoRenderEngine> = listOf(
        VideoRenderEngine.SURFACE_VIEW,
        VideoRenderEngine.TEXTURE_VIEW
    )

    fun labels(context: Context): List<String> = MODES.map { mode ->
        when (mode) {
            VideoRenderEngine.SURFACE_VIEW ->
                context.getString(R.string.playback_render_surface)
            VideoRenderEngine.TEXTURE_VIEW ->
                context.getString(R.string.playback_render_texture)
        }
    }

    fun indexOf(mode: VideoRenderEngine): Int {
        val index = MODES.indexOf(mode)
        return if (index >= 0) index else MODES.indexOf(PlaybackPlatformDefaults.MOBILE.videoRenderEngine)
    }

    fun modeAt(index: Int): VideoRenderEngine =
        MODES.getOrElse(index) { PlaybackPlatformDefaults.MOBILE.videoRenderEngine }
}

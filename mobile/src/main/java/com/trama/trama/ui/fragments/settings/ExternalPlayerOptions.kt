package com.trama.trama.ui.fragments.settings

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults

object ExternalPlayerOptions {

    val MODES: List<ExternalPlayerMode> = listOf(
        ExternalPlayerMode.YES,
        ExternalPlayerMode.NO,
        ExternalPlayerMode.VOD_ONLY,
        ExternalPlayerMode.TV_ONLY
    )

    fun labels(context: Context): List<String> = MODES.map { mode ->
        when (mode) {
            ExternalPlayerMode.YES ->
                context.getString(R.string.playback_external_yes)
            ExternalPlayerMode.NO ->
                context.getString(R.string.playback_external_no)
            ExternalPlayerMode.VOD_ONLY ->
                context.getString(R.string.playback_external_vod_only)
            ExternalPlayerMode.TV_ONLY ->
                context.getString(R.string.playback_external_tv_only)
        }
    }

    fun indexOf(mode: ExternalPlayerMode): Int {
        val index = MODES.indexOf(mode)
        return if (index >= 0) index else MODES.indexOf(PlaybackPlatformDefaults.MOBILE.externalPlayerMode)
    }

    fun modeAt(index: Int): ExternalPlayerMode =
        MODES.getOrElse(index) { PlaybackPlatformDefaults.MOBILE.externalPlayerMode }
}

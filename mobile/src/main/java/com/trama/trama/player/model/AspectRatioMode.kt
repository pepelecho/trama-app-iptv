package com.trama.trama.player.model

import com.trama.trama.data.local.model.PlaybackAspectPreference

enum class AspectRatioMode {
    ORIGINAL,
    FIT_16_9,
    FIT_4_3,
    FILL,
    ZOOM,
    STRETCH,
    CROP;

    /** Ver [PlaybackAspectPreference]: mismos valores 1:1, es el equivalente persistible de este
     * modo (el motor de reproducción no depende de la capa de datos, así que no comparten un
     * único enum, pero la correspondencia es directa). */
    fun toPreference(): PlaybackAspectPreference = when (this) {
        ORIGINAL -> PlaybackAspectPreference.ORIGINAL
        FIT_16_9 -> PlaybackAspectPreference.FIT_16_9
        FIT_4_3 -> PlaybackAspectPreference.FIT_4_3
        FILL -> PlaybackAspectPreference.FILL
        ZOOM -> PlaybackAspectPreference.ZOOM
        STRETCH -> PlaybackAspectPreference.STRETCH
        CROP -> PlaybackAspectPreference.CROP
    }

    companion object {
        fun fromPreference(preference: PlaybackAspectPreference): AspectRatioMode = when (preference) {
            PlaybackAspectPreference.ORIGINAL -> ORIGINAL
            PlaybackAspectPreference.FIT_16_9 -> FIT_16_9
            PlaybackAspectPreference.FIT_4_3 -> FIT_4_3
            PlaybackAspectPreference.FILL -> FILL
            PlaybackAspectPreference.ZOOM -> ZOOM
            PlaybackAspectPreference.STRETCH -> STRETCH
            PlaybackAspectPreference.CROP -> CROP
        }
    }
}

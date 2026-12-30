package com.trama.trama.ui.player

import android.os.SystemClock

/**
 * Último instante (`elapsedRealtime`) en que el reproductor en directo llegó a reproducir. Lo usa
 * el arranque automático de TV para no montar Inicio por detrás mientras el primer canal arranca:
 * Inicio (portada, filas, imágenes) acaparaba el hilo principal justo en esos segundos.
 */
object PlaybackStartSignal {

    @Volatile
    private var lastPlayingAtElapsedMs = 0L

    fun markPlaying() {
        lastPlayingAtElapsedMs = SystemClock.elapsedRealtime()
    }

    /** `true` si algún canal ha llegado a reproducirse desde [sinceElapsedMs]. */
    fun playedSince(sinceElapsedMs: Long): Boolean = lastPlayingAtElapsedMs >= sinceElapsedMs
}

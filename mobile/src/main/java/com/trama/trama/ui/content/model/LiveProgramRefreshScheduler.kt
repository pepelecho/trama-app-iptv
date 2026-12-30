package com.trama.trama.ui.content.model

import android.os.Handler
import android.os.Looper

/**
 * Programa un único callback para el instante exacto (con un margen mínimo) en que cambia el
 * programa EPG "actual" — en vez de sondear a un intervalo fijo, que actualiza con un retraso
 * que depende de en qué punto del intervalo se entró a la pantalla (hasta el intervalo completo
 * de diferencia: con un sondeo cada 60s, un usuario que entra justo después de un tick espera
 * casi un minuto de más que otro que entra justo antes). Reutilizado por el slider de Inicio
 * (móvil y TV), el apartado TV, la guía y el reproductor
 * ([com.trama.trama.ui.player.PlayerLiveProgramRefresher], que delega aquí).
 */
class LiveProgramRefreshScheduler(
    private val onRefresh: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var refreshRunnable: Runnable? = null

    /** [boundaryEpochMs] es el instante en que hay que volver a mirar qué programa está en antena:
     * el fin del programa actual, o el inicio del siguiente si ahora mismo no hay ninguno emitiendo. */
    fun schedule(boundaryEpochMs: Long) {
        cancel()
        val now = System.currentTimeMillis()
        val delayMs = if (boundaryEpochMs > now) {
            (boundaryEpochMs - now + BOUNDARY_GRACE_MS).coerceAtMost(MAX_DELAY_MS)
        } else {
            MIN_DELAY_MS
        }
        val runnable = Runnable { onRefresh() }
        refreshRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    fun cancel() {
        refreshRunnable?.let { handler.removeCallbacks(it) }
        refreshRunnable = null
    }

    companion object {
        /** Pequeño margen tras el instante exacto para no disparar el refresco un pelín antes de
         * que la comparación startTime<=now<endTime del propio programa lo dé por terminado. */
        private const val BOUNDARY_GRACE_MS = 500L
        private const val MIN_DELAY_MS = 500L
        private const val MAX_DELAY_MS = 3_600_000L
    }
}

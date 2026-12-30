package com.trama.trama.data.repository

import com.trama.trama.data.local.EpgDiskCacheStore
import com.trama.trama.data.local.entities.EpgSourceEntity

object EpgUpdatePolicy {

    private const val MILLIS_PER_HOUR = 3_600_000L

    /**
     * Nº de rechazos consecutivos ([com.trama.trama.data.epg.EpgIngestPipeline.Result.Rejected])
     * a partir del cual se deja de reintentar en cada arranque/ciclo periódico. Un rechazo es un
     * documento descargado correctamente pero inválido (p. ej. sin canales): no es un fallo de
     * red transitorio, así que reintentarlo cada vez es puro desperdicio si ya ha fallado varias
     * veces seguidas de la misma forma.
     */
    private const val REJECTION_BACKOFF_THRESHOLD = 3

    /** Cuánto se deja de reintentar una fuente que superó el umbral anterior. */
    private const val REJECTION_COOLDOWN_HOURS = 24 * 7L

    /**
     * `updateIntervalHours`: `null` = manual, `N > 0` = cada N horas, y
     * [PlaylistUpdatePolicy.ON_APP_OPEN_HOURS] (`0`) = "Actualizar al abrir la app". Esta última
     * solo toca cuando la comprobación viene de abrir la app ([onAppLaunch]), nunca del worker
     * periódico, y como mucho una vez por apertura (mismo margen que las listas, ver
     * [PlaylistUpdatePolicy.ON_APP_OPEN_MIN_GAP_MS]).
     */
    fun shouldRefresh(
        source: EpgSourceEntity,
        lastFetchedAt: Long?,
        rejectionState: EpgDiskCacheStore.RejectionState? = null,
        onAppLaunch: Boolean = false
    ): Boolean {
        if (!source.enabled) return false
        val intervalHours = source.updateIntervalHours ?: return false
        val onAppOpenMode = intervalHours == PlaylistUpdatePolicy.ON_APP_OPEN_HOURS
        if (intervalHours < 0) return false
        if (onAppOpenMode && !onAppLaunch) return false
        if (rejectionState != null && rejectionState.consecutiveRejections >= REJECTION_BACKOFF_THRESHOLD) {
            val cooldownMs = REJECTION_COOLDOWN_HOURS * MILLIS_PER_HOUR
            if (System.currentTimeMillis() - rejectionState.lastAttemptAt < cooldownMs) return false
        }
        if (lastFetchedAt == null) return true
        val elapsedMs = System.currentTimeMillis() - lastFetchedAt
        if (onAppOpenMode) return elapsedMs >= PlaylistUpdatePolicy.ON_APP_OPEN_MIN_GAP_MS
        return elapsedMs >= intervalHours * MILLIS_PER_HOUR
    }
}

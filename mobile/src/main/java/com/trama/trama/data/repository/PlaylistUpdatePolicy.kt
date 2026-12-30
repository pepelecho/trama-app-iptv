package com.trama.trama.data.repository

import com.trama.trama.data.local.entities.PlaylistEntity

/**
 * Cuándo se actualiza sola una lista. Lo decide un único ajuste, el desplegable "Intervalo de
 * actualización" ([PlaylistEntity.updateIntervalHours]):
 *  - `null`: nunca (solo a mano);
 *  - [ON_APP_OPEN_HOURS] (`0`): al abrir la app;
 *  - `N > 0`: cada N horas (refresco periódico en segundo plano).
 *
 * El antiguo interruptor "Actualizar al abrir la app" ([PlaylistEntity.autoUpdate]) ya no se usa:
 * esa elección es ahora una opción más del desplegable. La columna se conserva (y el backup la
 * sigue leyendo) solo por compatibilidad.
 */
object PlaylistUpdatePolicy {

    /** Valor de `updateIntervalHours` que significa "Actualizar al abrir la app" (listas y EPG). */
    const val ON_APP_OPEN_HOURS = 0

    private const val MILLIS_PER_HOUR = 3_600_000L

    /**
     * "Al abrir la app" = una vez por apertura, no una por cada vez que Android recrea la pantalla
     * principal (en TV pasa a menudo: HDMI-CEC, cambio de modo de pantalla, despertar...). Sin
     * este margen cada recreación relanzaba una importación completa de varios minutos.
     */
    const val ON_APP_OPEN_MIN_GAP_MS = MILLIS_PER_HOUR

    /** Refresco periódico: intervalo en horas transcurrido desde la última actualización. */
    fun shouldRefreshByInterval(playlist: PlaylistEntity): Boolean {
        if (!playlist.enabled) return false
        val intervalHours = playlist.updateIntervalHours ?: return false
        if (intervalHours <= 0) return false
        val lastUpdate = playlist.lastUpdate ?: return true
        val elapsedMs = System.currentTimeMillis() - lastUpdate
        return elapsedMs >= intervalHours * MILLIS_PER_HOUR
    }

    /** Al abrir la app: solo las listas con la opción "Actualizar al abrir la app". */
    fun shouldRefreshOnAppLaunch(playlist: PlaylistEntity): Boolean {
        if (!playlist.enabled) return false
        if (playlist.updateIntervalHours != ON_APP_OPEN_HOURS) return false
        val lastUpdate = playlist.lastUpdate ?: return true
        return System.currentTimeMillis() - lastUpdate >= ON_APP_OPEN_MIN_GAP_MS
    }
}

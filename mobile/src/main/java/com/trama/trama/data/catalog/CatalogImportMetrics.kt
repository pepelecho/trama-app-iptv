package com.trama.trama.data.catalog

import android.os.SystemClock
import com.trama.trama.core.util.TramaLog

/**
 * Instrumentación de solo-lectura para medir, con datos reales de dispositivo, dónde se va el
 * tiempo durante una importación Xtream: conexión, descarga+parseo por sección, contrapresión de
 * la cola de escritura, cada `INSERT` en Room y el rebuild de FTS. Nunca debe alterar ningún
 * resultado ni control de flujo — solo mide tiempos y registra logs bajo el tag
 * "Trama:CatalogImportMetrics" (filtrable en logcat con `adb logcat -s Trama:CatalogImportMetrics`).
 */
object CatalogImportMetrics {

    private const val TAG = "CatalogImportMetrics"

    /** Desactivar aquí si en algún momento se quiere silenciar toda la instrumentación. */
    var enabled: Boolean = true

    // SystemClock no está disponible (sin mockear) en tests JVM puros: cualquier fallo al medir
    // cae a 0 en vez de propagar, para que la instrumentación nunca pueda romper tests.
    fun now(): Long = try { SystemClock.elapsedRealtime() } catch (_: Throwable) { 0L }

    fun elapsedMs(startedAt: Long): Long = try { SystemClock.elapsedRealtime() - startedAt } catch (_: Throwable) { 0L }

    /**
     * Log estructurado de un evento medido. [durationMs] es opcional (para eventos que solo
     * marcan un resumen sin una única duración, como el recuento final). [fields] son pares
     * clave/valor libres para contexto (playlistId, recuentos, tamaños de cola, etc.).
     */
    fun log(event: String, durationMs: Long? = null, vararg fields: Pair<String, Any?>) {
        if (!enabled) return
        // La instrumentación nunca debe poder romper la app ni los tests.
        try {
            val builder = StringBuilder(event)
            if (durationMs != null) {
                builder.append(" durationMs=").append(durationMs)
            }
            for ((key, value) in fields) {
                builder.append(' ').append(key).append('=').append(value)
            }
            TramaLog.d(TAG, builder.toString())
        } catch (_: Throwable) {
        }
    }
}

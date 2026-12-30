package com.trama.trama.data.epg

import android.os.SystemClock
import com.trama.trama.core.util.TramaLog

/**
 * Instrumentación de solo-lectura para medir el flujo de carga de la EPG (Fase 1 del plan
 * de migración incremental a Room).
 *
 * No debe alterar ningún resultado ni control de flujo: únicamente mide tiempos/memoria y
 * registra logs bajo el tag "Trama:EpgMetrics" (filtrable en logcat) para poder comparar,
 * cuando llegue el momento, el sistema actual contra la futura persistencia en Room.
 */
object EpgMetrics {

    private const val TAG = "EpgMetrics"

    /** Desactivar aquí si en algún momento se quiere silenciar toda la instrumentación. */
    var enabled: Boolean = true

    // SystemClock no está disponible (sin mockear) en tests JVM puros: cualquier fallo al
    // medir cae a 0 en vez de propagar, para que la instrumentación nunca pueda romper tests.
    fun now(): Long = try { SystemClock.elapsedRealtime() } catch (_: Throwable) { 0L }

    fun elapsedMs(startedAt: Long): Long = try { SystemClock.elapsedRealtime() - startedAt } catch (_: Throwable) { 0L }

    /** Memoria Java aproximada en uso (total - free), en KB. No incluye heap nativo. */
    fun heapUsedKb(): Long = try {
        val runtime = Runtime.getRuntime()
        (runtime.totalMemory() - runtime.freeMemory()) / 1024
    } catch (_: Throwable) {
        0L
    }

    /**
     * Log estructurado de un evento medido. [durationMs] es opcional (para eventos que solo
     * marcan un punto del flujo, como un cache hit). [fields] son pares clave/valor libres
     * para contexto (playlistId, sourceId, recuentos, etc.).
     */
    fun log(event: String, durationMs: Long? = null, vararg fields: Pair<String, Any?>) {
        if (!enabled) return
        // La instrumentación nunca debe poder romper la app ni los tests (p. ej. Log.d sin
        // mockear en tests JVM puros): cualquier fallo al registrar se ignora en silencio.
        try {
            val builder = StringBuilder(event)
            if (durationMs != null) {
                builder.append(" durationMs=").append(durationMs)
            }
            for ((key, value) in fields) {
                builder.append(' ').append(key).append('=').append(value)
            }
            // DIAG temporal (investigación arranque en frío): hilo emisor, para saber si la
            // ingesta EPG compite por el mismo pool de Dispatchers.IO que otras tareas de arranque.
            builder.append(" thread=").append(Thread.currentThread().name)
            TramaLog.d(TAG, builder.toString())
        } catch (_: Throwable) {
        }
    }
}

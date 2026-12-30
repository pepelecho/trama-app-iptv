package com.trama.trama.core.util

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * DIAGNÓSTICO TEMPORAL (auditoría "trabón tras restaurar backup", 2026-09-25). Solo escribe logs:
 * no altera ningún resultado ni control de flujo. Tag único `CATALOG_DEBUG`, filtrable con
 * `adb logcat -s CATALOG_DEBUG`. Cada línea lleva sección ([RESTORE]/[CATALOG]/[SERIES]), hilo y
 * timestamp monotónico (ms desde el arranque del dispositivo) para poder reconstruir la secuencia
 * completa y medir esperas entre eventos aunque logcat reordene líneas de distintos hilos.
 *
 * Nivel INFO vía `Log.println`: `proguard-rules.pro` elimina `Log.d`/`Log.i` en TODO release, pero
 * no `println`, así que estas líneas SÍ salen en un release compilado con `-PtramaLogs=true`
 * (`TramaLog.ENABLED`). Con `tramaLogs=false` (producción) `ENABLED` es `false` y además
 * `proguard-strip-logs.pro` elimina la llamada: coste cero.
 */
object CatalogDebugLog {

    const val TAG = "CATALOG_DEBUG"

    fun now(): Long = try { SystemClock.elapsedRealtime() } catch (_: Throwable) { 0L }

    fun elapsedMs(startedAt: Long): Long = now() - startedAt

    fun restore(message: String) = log("RESTORE", message)

    fun catalog(message: String) = log("CATALOG", message)

    fun series(message: String) = log("SERIES", message)

    fun log(section: String, message: String) {
        if (!TramaLog.ENABLED) return
        try {
            Log.println(
                Log.INFO,
                TAG,
                "[$section] t=${now()} thread=${Thread.currentThread().name} $message"
            )
        } catch (_: Throwable) {
        }
    }
}

/**
 * Sonda de bloqueos del hilo principal, SOLO diagnóstico: se programa un `Runnable` cada
 * [INTERVAL_MS] en el Looper principal y se mide cuánto tarde llega respecto a lo esperado. Si el
 * retraso supera [STALL_THRESHOLD_MS], el hilo principal estuvo ocupado/bloqueado ese tiempo (no
 * pudo procesar mensajes): eso distingue "spinner porque Room tarda en IO" (sin stalls) de
 * "la UI no responde porque Main está bloqueado" (stalls largos). Se arranca al abrir
 * Películas/Series y se para al destruir la pantalla; no toca nada más.
 */
object MainThreadStallProbe {

    private const val INTERVAL_MS = 500L
    private const val STALL_THRESHOLD_MS = 250L

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var owner: String = ""
    private var expectedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val nowMs = CatalogDebugLog.now()
            val late = nowMs - expectedAt
            if (late >= STALL_THRESHOLD_MS) {
                CatalogDebugLog.series("main-thread STALL ~${late}ms (owner=$owner)")
            }
            expectedAt = nowMs + INTERVAL_MS
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    fun start(ownerName: String) {
        if (!TramaLog.ENABLED) return
        if (running) return
        running = true
        owner = ownerName
        expectedAt = CatalogDebugLog.now() + INTERVAL_MS
        handler.postDelayed(tick, INTERVAL_MS)
        CatalogDebugLog.series("main-thread probe START (owner=$owner)")
    }

    fun stop(ownerName: String) {
        if (!running || owner != ownerName) return
        running = false
        handler.removeCallbacks(tick)
        CatalogDebugLog.series("main-thread probe STOP (owner=$owner)")
    }
}

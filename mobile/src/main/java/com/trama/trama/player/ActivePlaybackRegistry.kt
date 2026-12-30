package com.trama.trama.player

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cuenta cuántas Activities de reproducción están en primer plano (entre `onStart` y `onStop`).
 *
 * Lo consulta el gate de evicción de [com.trama.trama.data.local.cache.CacheManager] (S3): con
 * una reproducción activa NO se ejecuta evicción destructiva, para no competir por I/O de disco
 * ni borrar shaders / copias que el motor pueda estar usando.
 *
 * Es un `object` usado como observer en varias Activities; cada `Lifecycle` despacha sus propios
 * `onStart`/`onStop` de forma balanceada, así que el contador vuelve a 0 al salir de todas.
 */
object ActivePlaybackRegistry : DefaultLifecycleObserver {

    private val active = AtomicInteger(0)

    override fun onStart(owner: LifecycleOwner) {
        active.incrementAndGet()
    }

    override fun onStop(owner: LifecycleOwner) {
        if (active.decrementAndGet() < 0) active.set(0)
    }

    fun isActive(): Boolean = active.get() > 0

    /**
     * Suspende hasta que no haya ninguna reproducción en primer plano durante [graceMs] seguidos.
     *
     * Para trabajo de fondo pesado (reconciliación del catálogo, clasificación de Deportes): en el
     * Streamer compiten por CPU y memoria con el extractor y el decodificador en el arranque del
     * reproductor, que es cuando más se nota (2026-10-03: reconciliación de 13 s y GC cada 2 s
     * solapados con la apertura de una película). El margen evita arrancar justo en un zapeo o en
     * el paso de la ficha al reproductor. Con [maxWaitMs] agotado devuelve igualmente, para que
     * una sesión de visionado muy larga no deje el trabajo colgado para siempre.
     */
    suspend fun awaitIdle(
        pollMs: Long = 5_000L,
        graceMs: Long = 10_000L,
        maxWaitMs: Long = 30L * 60_000L
    ) {
        val start = android.os.SystemClock.elapsedRealtime()
        var idleSinceMs = if (isActive()) -1L else start
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (isActive()) {
                idleSinceMs = -1L
            } else if (idleSinceMs < 0) {
                idleSinceMs = now
            }
            if (idleSinceMs >= 0 && now - idleSinceMs >= graceMs) return
            if (now - start >= maxWaitMs) return
            kotlinx.coroutines.delay(pollMs)
        }
    }

    /** Claves de [shouldDeferPeriodicWork]. Deportes la comparten el worker y la alarma. */
    const val PERIODIC_SPORTS = "sports"
    const val PERIODIC_EPG = "epg"
    const val PERIODIC_PLAYLISTS = "playlists"

    /** Deportes alimenta recordatorios: se aplaza menos (2 h como mucho) que EPG y listas (3 h). */
    const val MAX_SPORTS_DEFERRALS = 2
    const val MAX_CATALOG_DEFERRALS = 3

    /** Aplazamientos seguidos por tipo de trabajo periódico (ver [shouldDeferPeriodicWork]). */
    private val periodicDeferrals = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Para trabajo PERIÓDICO de fondo (workers de EPG, listas y Deportes, alarma de Deportes):
     * `true` = hay reproducción en primer plano y esta pasada debe saltarse; la siguiente
     * (cada hora) lo vuelve a intentar.
     *
     * Esas pasadas no esperaban al reproductor: en el Streamer los volcados de hilos de stalls
     * reales mostraban la clasificación de Deportes y el recorrido del catálogo quitando CPU al
     * extractor (ver `TramaApplication`). [awaitIdle] no sirve aquí: un worker tiene ~10 min de
     * ejecución y una alarma con `goAsync` mucho menos.
     *
     * Con [maxConsecutive] aplazamientos seguidos para la misma [key] se deja pasar igualmente,
     * para que una TV que reproduce todo el día (autoarranque al último canal) no se quede sin
     * EPG ni agenda deportiva. El contador vive en memoria: si el proceso muere, no hay
     * reproducción que proteger.
     */
    fun shouldDeferPeriodicWork(key: String, maxConsecutive: Int): Boolean {
        if (!isActive()) {
            periodicDeferrals.remove(key)
            return false
        }
        val count = periodicDeferrals.merge(key, 1) { a, b -> a + b } ?: 1
        if (count > maxConsecutive) {
            periodicDeferrals.remove(key)
            return false
        }
        return true
    }
}

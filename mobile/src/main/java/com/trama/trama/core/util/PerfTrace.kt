package com.trama.trama.core.util

import android.os.SystemClock
import android.util.Log
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

/**
 * INSTRUMENTACIÓN TEMPORAL — auditoría de lentitud de imágenes al arrancar (Hero + logos de
 * canal). Objetivo: distinguir en Logcat si el retraso está en Glide (recuperar de caché) o en el
 * código que tarda en llegar a pedir la imagen (arranque de Activity/Fragment/RecyclerView).
 *
 * QUITAR TRAS MEDIR. No cambia comportamiento ni arquitectura: `mark()` solo escribe un log.
 *
 * Cómo leer los logs: `adb logcat -s PERF` (o filtrar "PERF" en Logcat de Android Studio).
 * Cada línea lleva `dt=<ms>` = milisegundos desde el primer `mark()` de este proceso (referencia
 * = arranque de `TramaApplication`). Comparar `dt` entre eventos da la duración de cada tramo.
 */
object PerfTrace {

    private const val TAG = "PERF"
    private val startElapsedMs = SystemClock.elapsedRealtime()

    fun mark(event: String, extra: String = "") {
        val now = SystemClock.elapsedRealtime()
        Log.i(TAG, "$event dt=${now - startElapsedMs}ms${if (extra.isNotBlank()) " $extra" else ""}")
    }

    /** Mide una operación (síncrona o `suspend`): log de inicio y fin con la duración propia (no
     * solo `dt` acumulado desde el arranque). */
    suspend inline fun <T> span(name: String, extra: String = "", block: suspend () -> T): T {
        mark("${name}_START", extra)
        val t0 = SystemClock.elapsedRealtime()
        val result = block()
        val elapsed = SystemClock.elapsedRealtime() - t0
        mark("${name}_END", "durMs=$elapsed $extra")
        return result
    }

    /**
     * `RequestListener` de Glide para saber, con timestamp, si una imagen fue cache hit (disco o
     * memoria) o si tuvo que ir a red (`DataSource.REMOTE`), y cuándo quedó lista de verdad
     * (`onResourceReady`, justo antes de que Glide la meta en el `ImageView`).
     */
    fun <T : Any> glideListener(tag: String): RequestListener<T> = object : RequestListener<T> {
        override fun onLoadFailed(
            e: GlideException?,
            model: Any?,
            target: Target<T>,
            isFirstResource: Boolean
        ): Boolean {
            mark("GLIDE_LOAD_FAILED", "tag=$tag model=$model error=${e?.message}")
            return false
        }

        override fun onResourceReady(
            resource: T,
            model: Any,
            target: Target<T>?,
            dataSource: DataSource,
            isFirstResource: Boolean
        ): Boolean {
            mark("GLIDE_RESOURCE_READY", "tag=$tag dataSource=$dataSource isFirst=$isFirstResource model=$model")
            return false
        }
    }
}

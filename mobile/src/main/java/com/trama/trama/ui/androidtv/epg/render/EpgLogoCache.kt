package com.trama.trama.ui.androidtv.epg.render

import android.graphics.Bitmap
import android.util.LruCache

/**
 * Guía EPG canvas, Fase 4: caché de logos YA DECODIFICADOS para el renderer. `onDraw` solo hace
 * [get] (sin asignaciones, sin I/O); quien carga (Glide, fuera del hilo de dibujo y del Canvas)
 * llama a [put]. Vive en el ViewModel para sobrevivir a la ida y vuelta al reproductor.
 *
 * Acotada por bytes ([maxBytes]); los logos se decodifican a la celda de canal, así que caben
 * cientos en unos pocos MB. [failed] evita reintentar URLs rotas en cada frame.
 */
class EpgLogoCache(maxBytes: Int) {

    private val bitmaps = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val failed = HashSet<String>()
    private val inFlight = HashSet<String>()

    /** Logo listo para pintar, o null (no cargado / sin logo / fallido). Sin asignaciones. */
    fun get(url: String): Bitmap? = bitmaps.get(url)

    fun put(url: String, bitmap: Bitmap) {
        inFlight.remove(url)
        failed.remove(url)
        bitmaps.put(url, bitmap)
    }

    fun markFailed(url: String) {
        inFlight.remove(url)
        failed.add(url)
    }

    /** La carga terminó sin logo pero SIN ser un fallo del logo (cancelada por Glide, o sin
     *  memoria para la copia): deja de estar en vuelo y puede volver a pedirse. */
    fun release(url: String) {
        inFlight.remove(url)
    }

    /** Al abrir la guía: olvida fallos y cargas en vuelo de visitas anteriores (un fallo temporal
     *  no bloquea el logo toda la sesión). Los bitmaps ya cargados se conservan. */
    fun resetRequestState() {
        failed.clear()
        inFlight.clear()
    }

    /** true si hay que pedir la carga (ni cargado, ni fallido, ni en vuelo); marca en vuelo. */
    fun shouldRequest(url: String): Boolean {
        if (url.isBlank() || bitmaps.get(url) != null || url in failed || url in inFlight) return false
        inFlight.add(url)
        return true
    }

    fun clear() {
        bitmaps.evictAll()
        failed.clear()
        inFlight.clear()
    }

    val size: Int get() = bitmaps.size()
    val entries: Int get() = bitmaps.snapshot().size
}

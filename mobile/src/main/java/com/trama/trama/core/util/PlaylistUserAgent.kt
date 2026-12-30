package com.trama.trama.core.util

import com.trama.trama.BuildConfig

object PlaylistUserAgent {

    /**
     * User-Agent por defecto del motor **LibVLC**. Es el de un VLC de escritorio real y su versión
     * coincide con la de `libvlc-all` empaquetada (envuelve LibVLC 3.0.21). Una UA de VLC coherente
     * es de las más aceptadas/whitelisteadas por los paneles IPTV.
     */
    val LIBVLC_FALLBACK = "Trama/${BuildConfig.VERSION_NAME} (Android; LibVLC/3.0.21)"

    /**
     * User-Agent por defecto del motor Media3.
     * Identifica TRAMA (versión tomada de `BuildConfig.VERSION_NAME`, nunca escrita a mano) y el motor.
     */
    val MEDIA3_FALLBACK = "Trama/${BuildConfig.VERSION_NAME} (Android; Media3)"
    /**
     * Fallback genérico para HTTP que no es de reproducción (descarga de M3U, EPG/XMLTV, API Xtream).
     * Sin motor asociado: se usa la UA de VLC por ser la más neutra/aceptada.
     */
    val INTERNAL_FALLBACK = LIBVLC_FALLBACK

    /**
     * User-Agent HTTP genérico. La UA de la lista SIEMPRE tiene prioridad; si está vacía o es null se
     * aplica [INTERNAL_FALLBACK] sin persistirlo ni mostrarlo en UI.
     */
    fun forHttp(storedUserAgent: String?): String = resolve(storedUserAgent, INTERNAL_FALLBACK)

    /** UA para el motor LibVLC: UA de la lista si la hay; si no, [LIBVLC_FALLBACK]. */
    fun forVlc(storedUserAgent: String?): String = resolve(storedUserAgent, LIBVLC_FALLBACK)

    /** UA para el motor Media3: UA de la lista si la hay; si no, [MEDIA3_FALLBACK]. */
    fun forMedia3(storedUserAgent: String?): String = resolve(storedUserAgent, MEDIA3_FALLBACK)

    private fun resolve(storedUserAgent: String?, fallback: String): String =
        storedUserAgent?.trim().orEmpty().ifEmpty { fallback }
}

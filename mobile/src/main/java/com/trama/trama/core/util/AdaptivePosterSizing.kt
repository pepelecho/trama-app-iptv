package com.trama.trama.core.util

import android.content.Context
import com.trama.trama.core.constants.UiConstants

/**
 * Ancho de tarjeta de póster calculado dinámicamente a partir del ancho real de pantalla, en
 * vez del valor fijo `UiConstants.POSTER_WIDTH_DP` (161dp) usado hasta ahora en todos los
 * dispositivos por igual. En una pantalla ancha (Android TV) el mismo ancho fijo en dp deja
 * visibles muchas más tarjetas simultáneas que en un móvil (más decodificaciones de imagen y
 * binds concurrentes durante el scroll); aquí se hace crecer el ancho de tarjeta para acotar
 * cuántas caben a la vez, sin depender de detectar el tipo de dispositivo.
 *
 * La propiedad de seguridad clave es el `maxOf(...)` con el valor actual (161dp) como suelo: en
 * cualquier móvil real, `anchoDePantallaDp / TARGET_VISIBLE_CARDS` da un resultado menor que
 * 161, así que el resultado es siempre 161dp — el mismo tamaño que hoy, sin ningún cambio visual
 * en móvil. Solo en pantallas mucho más anchas que un móvil el cálculo supera ese suelo y crece.
 */
object AdaptivePosterSizing {

    private const val TARGET_VISIBLE_CARDS = 4.6f

    fun posterWidthDp(context: Context): Int {
        val metrics = context.resources.displayMetrics
        if (metrics.density <= 0f) return UiConstants.POSTER_WIDTH_DP
        val screenWidthDp = metrics.widthPixels / metrics.density
        val computedWidthDp = screenWidthDp / TARGET_VISIBLE_CARDS
        return maxOf(UiConstants.POSTER_WIDTH_DP, computedWidthDp.toInt())
    }

    /** Tamaño de tarjeta en px, preservando el aspect ratio 161:226 del layout original. */
    fun posterSizePx(context: Context): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val widthDp = posterWidthDp(context)
        val heightDp = widthDp * UiConstants.POSTER_HEIGHT_DP / UiConstants.POSTER_WIDTH_DP
        return (widthDp * density).toInt() to (heightDp * density).toInt()
    }
}

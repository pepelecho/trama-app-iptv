package com.trama.trama.core.util

import android.content.Context
import android.view.View

/**
 * Límites de decodificación de imágenes para evitar bitmaps enormes en pantallas TV 1080p/4K.
 */
object ImageLoadLimits {

    const val MAX_DECODE_WIDTH_PX = 960
    const val MAX_DECODE_HEIGHT_PX = 540

    /** Altura del carrusel hero en Home (`item_home_feed_header`). */
    const val HOME_CAROUSEL_HEIGHT_DP = 650

    fun cappedWidth(requestedWidth: Int): Int = minOf(requestedWidth, MAX_DECODE_WIDTH_PX)

    fun cappedHeight(requestedHeight: Int): Int = minOf(requestedHeight, MAX_DECODE_HEIGHT_PX)

    /**
     * Escala respetando el aspect ratio del contenedor para que centerCrop no recorte de más.
     */
    fun sizePreservingAspect(
        viewWidthPx: Int,
        viewHeightPx: Int,
        maxWidth: Int = MAX_DECODE_WIDTH_PX,
        maxHeight: Int = MAX_DECODE_HEIGHT_PX
    ): Pair<Int, Int> {
        if (viewWidthPx <= 0 || viewHeightPx <= 0) return maxWidth to maxHeight
        var width = viewWidthPx
        var height = viewHeightPx
        if (width > maxWidth) {
            height = (height * maxWidth.toFloat() / width).toInt().coerceAtLeast(1)
            width = maxWidth
        }
        if (height > maxHeight) {
            width = (width * maxHeight.toFloat() / height).toInt().coerceAtLeast(1)
            height = maxHeight
        }
        return width to height
    }

    /** Tamaño de decode alineado al ImageView ya medido; null si aún no tiene layout. */
    fun sizeForView(
        view: View,
        maxWidth: Int = MAX_DECODE_WIDTH_PX,
        maxHeight: Int = MAX_DECODE_HEIGHT_PX
    ): Pair<Int, Int>? {
        if (view.width <= 0 || view.height <= 0) return null
        return sizePreservingAspect(view.width, view.height, maxWidth, maxHeight)
    }

    fun carouselSizePx(context: Context, heightDp: Int = HOME_CAROUSEL_HEIGHT_DP): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        return sizePreservingAspect(
            viewWidthPx = dm.widthPixels,
            viewHeightPx = (heightDp * dm.density).toInt()
        )
    }
}

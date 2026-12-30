package com.trama.trama.ui.common

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider

/**
 * Recorta la vista (y sus hijos) con esquinas redondeadas. Los bordes de foco de las carátulas ya
 * son redondeados, pero la imagen de dentro no se recortaba y sus esquinas cuadradas sobresalían
 * del borde al enfocar.
 */
fun View.clipToRoundedCorners(radiusDp: Float) {
    val radiusPx = radiusDp * resources.displayMetrics.density
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}

/** Radio común de las carátulas (el mismo que sus bordes de foco). */
const val POSTER_CORNER_RADIUS_DP = 6f

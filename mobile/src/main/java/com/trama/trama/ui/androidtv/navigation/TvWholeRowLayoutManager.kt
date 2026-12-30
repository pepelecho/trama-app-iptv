package com.trama.trama.ui.androidtv.navigation

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Lista vertical de FILAS (título + carrusel horizontal) para pantallas TV sin Hero.
 *
 * Al enfocar una tarjeta, RecyclerView solo se desplaza lo justo para que ESA tarjeta sea visible:
 * al volver arriba (↑ o ATRÁS) el título de la fila se quedaba cortado fuera de pantalla y se veía
 * "de la primera tarjeta para abajo", sin forma de recuperar la posición original. Aquí el
 * rectángulo pedido se amplía a la fila ENTERA -- título incluido, y también la separación entre
 * filas ([RecyclerView.ItemDecoration]) --, así que cada fila enfocada se ve completa y la fila 0
 * devuelve la lista EXACTAMENTE a su posición inicial (desplazamiento 0), no unos dp por debajo.
 *
 * Mismo comportamiento que ya tenían Deportes y el buscador con su propia copia privada.
 */
class TvWholeRowLayoutManager(context: Context) : LinearLayoutManager(context) {

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean
    ): Boolean = super.requestChildRectangleOnScreen(
        parent,
        child,
        Rect(
            0,
            -getTopDecorationHeight(child),
            child.width,
            child.height + getBottomDecorationHeight(child)
        ),
        immediate,
        false
    )
}

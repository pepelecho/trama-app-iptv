package com.trama.trama.ui.androidtv.navigation

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager

/**
 * Lista (1 columna) o rejilla TV cuyo contenido se navega con el foco por defecto de Android --
 * tarjetas sin navegación D-pad propia (`enableRowDpad = false`) -- pero con los BORDES bajo
 * control: sin esto, la búsqueda de foco del sistema es puramente geométrica y desde un borde
 * salta a cualquier vista "cercana" de la pantalla (otro panel, el rail), o no llega nunca al
 * menú cuando no hay nada alineado a la izquierda.
 *
 *  - IZQUIERDA en la primera columna -> [onExitLeft] (rail principal o columna de secciones).
 *  - ARRIBA en la primera fila / ABAJO en la última / DERECHA en la última columna -> se queda.
 *
 * Devolver `focused` desde [onInterceptFocusSearch] significa "no mover el foco".
 */
class TvEdgeAwareGridLayoutManager(
    context: Context,
    spanCount: Int = 1,
    private val onExitLeft: () -> Unit
) : GridLayoutManager(context, spanCount) {

    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val itemView = findContainingItemView(focused) ?: return null
        val position = getPosition(itemView)
        val count = itemCount
        if (position < 0 || count <= 0) return null
        val span = spanCount.coerceAtLeast(1)
        val column = position % span
        val lastRowStart = ((count - 1) / span) * span
        return when (direction) {
            View.FOCUS_LEFT -> if (column == 0) {
                // Tras el retorno: mover el foco DENTRO de una búsqueda de foco en curso la confunde.
                focused.post { onExitLeft() }
                focused
            } else {
                null
            }
            View.FOCUS_RIGHT -> if (column == span - 1 || position == count - 1) focused else null
            View.FOCUS_UP -> if (position < span) focused else null
            View.FOCUS_DOWN -> when {
                position >= lastRowStart -> focused
                // Última fila incompleta y sin tarjeta justo debajo: baja a la última tarjeta.
                position + span > count - 1 -> findViewByPosition(count - 1)
                else -> null
            }
            else -> null
        }
    }
}

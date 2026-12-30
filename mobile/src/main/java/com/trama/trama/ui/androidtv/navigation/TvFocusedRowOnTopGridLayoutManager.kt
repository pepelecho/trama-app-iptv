package com.trama.trama.ui.androidtv.navigation

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Rejilla TV a pantalla completa ("ver más" de una categoría de Cine/Series o de una fila de
 * Deportes).
 *
 * Por defecto RecyclerView desplaza solo lo justo para que la tarjeta enfocada quepa: al bajar la
 * dejaba pegada al borde INFERIOR y empujaba todo hacia arriba, con la fila anterior cortada a
 * medias bajo el título; al subir pasaba lo contrario, y el cursor iba dando saltos entre el borde
 * de abajo y el de arriba. Aquí la fila enfocada se alinea siempre ARRIBA, justo bajo el título:
 * se ve entera, con la siguiente asomando debajo, y ninguna fila queda cortada por arriba. Al
 * final de la lista el propio RecyclerView limita el desplazamiento.
 *
 * Con la cruceta mantenida, las pulsaciones llegan más rápido que la animación: encadenar
 * smoothScrollBy calculados sobre una posición que todavía se está moviendo acababa pasándose y
 * dejaba la tarjeta enfocada por encima del borde superior (cursor invisible). Por eso, si ya hay
 * un desplazamiento en curso, se corta, se recalcula la distancia desde la posición ya quieta y se
 * anima de nuevo con una animación corta (un salto seco rompía la sensación de recorrer la
 * lista); y al pararse el desplazamiento se comprueba que la tarjeta enfocada sigue a la vista.
 */
class TvFocusedRowOnTopGridLayoutManager(context: Context, spanCount: Int) :
    GridLayoutManager(context, spanCount) {

    private var recyclerView: RecyclerView? = null
    /** Evita que el stopScroll() de una pulsación rápida dispare la corrección de [onScrollStateChanged]. */
    private var aligningFocus = false

    /**
     * true mientras se procesa una repetición de tecla (cruceta MANTENIDA). La pantalla que use
     * este gestor lo activa alrededor de cada repetición y las espacia a [HELD_KEY_ROW_INTERVAL_MS]:
     * cada fila se recorre entonces con un tramo LINEAL de esa misma duración que empalma con el
     * siguiente, y la lista avanza a velocidad constante en vez de arrancar y frenar ~20 veces por
     * segundo (las animaciones que deceleran, cortadas a cada repetición, iban a trompicones).
     */
    var holdingKey = false

    override fun onAttachedToWindow(view: RecyclerView) {
        super.onAttachedToWindow(view)
        recyclerView = view
    }

    override fun onDetachedFromWindow(view: RecyclerView, recycler: RecyclerView.Recycler) {
        super.onDetachedFromWindow(view, recycler)
        recyclerView = null
    }

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean
    ): Boolean {
        val scrollInProgress = parent.scrollState != RecyclerView.SCROLL_STATE_IDLE
        if (scrollInProgress) {
            aligningFocus = true
            parent.stopScroll()
            aligningFocus = false
        }
        // Calculado DESPUÉS de parar: la posición del hijo ya no se mueve bajo nuestros pies.
        val dy = alignToTopDelta(child)
        if (dy == 0) return false
        when {
            immediate -> parent.scrollBy(0, dy)
            // Cruceta mantenida: tramo lineal algo más largo que el intervalo entre filas, para que
            // nunca quede parado entre una repetición y la siguiente.
            holdingKey -> parent.smoothScrollBy(0, dy, heldInterpolator, HELD_KEY_ROW_INTERVAL_MS.toInt() + HELD_SEGMENT_OVERLAP_MS)
            // Encadenada: animación corta que parte de donde se quedó la anterior, para que la
            // lista se siga viendo deslizar en vez de saltar de golpe a la fila nueva.
            scrollInProgress -> parent.smoothScrollBy(0, dy, chainedInterpolator, CHAINED_SCROLL_MS)
            else -> parent.smoothScrollBy(0, dy)
        }
        return true
    }

    override fun onScrollStateChanged(state: Int) {
        super.onScrollStateChanged(state)
        if (state != RecyclerView.SCROLL_STATE_IDLE || aligningFocus) return
        val parent = recyclerView ?: return
        val focused = focusedChild ?: return
        val fullyVisible = getDecoratedTop(focused) >= paddingTop &&
            getDecoratedBottom(focused) <= height - paddingBottom
        if (fullyVisible) return
        val dy = alignToTopDelta(focused)
        if (dy != 0) parent.scrollBy(0, dy)
    }

    private fun alignToTopDelta(child: View): Int {
        val topMargin = (child.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0
        return getDecoratedTop(child) - topMargin - paddingTop
    }

    companion object {
        /** Ritmo de avance con la cruceta mantenida: una fila cada este tiempo (≈7,7 filas/s). */
        const val HELD_KEY_ROW_INTERVAL_MS = 130L
        private const val HELD_SEGMENT_OVERLAP_MS = 40
        /** Pulsaciones sueltas encadenadas: más corta que la animación por defecto. */
        private const val CHAINED_SCROLL_MS = 180
        private val chainedInterpolator = DecelerateInterpolator()
        private val heldInterpolator = LinearInterpolator()
    }
}

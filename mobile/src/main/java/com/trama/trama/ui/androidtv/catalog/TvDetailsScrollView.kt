package com.trama.trama.ui.androidtv.catalog

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.KeyEvent
import androidx.core.widget.NestedScrollView

/**
 * Scroll vertical de la ficha de detalle TV. El desplazamiento lo decide la propia ficha por
 * secciones (ver [TvCatalogDetailsActivity]), así que se anulan los dos automatismos de
 * [NestedScrollView] que compiten con eso:
 *  - el auto-scroll mínimo al cambiar el foco (dejaba la sección a medio asomar), y
 *  - el secuestro de ↑/↓ (si el siguiente focusable quedaba "lejos", desplazaba media página
 *    sin mover el foco).
 * Con ambos fuera, el D-pad usa la búsqueda de foco normal del sistema.
 */
class TvDetailsScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : NestedScrollView(context, attrs, defStyleAttr) {

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = 0

    override fun executeKeyEvent(event: KeyEvent): Boolean = false
}

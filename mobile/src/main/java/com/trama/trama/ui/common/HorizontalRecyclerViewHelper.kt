package com.trama.trama.ui.common

import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Configura filas horizontales anidadas para que el arrastre lateral
 * compita mejor con el scroll vertical del contenedor padre.
 */
object HorizontalRecyclerViewHelper {

    private const val SCROLL_SETUP_TAG = "trama_horizontal_scroll_setup"

    fun prepare(
        recyclerView: RecyclerView,
        horizontalBias: Float = NestedScrollTouchHelper.DEFAULT_HORIZONTAL_BIAS
    ) {
        if (recyclerView.layoutManager == null) {
            recyclerView.layoutManager = LinearLayoutManager(
                recyclerView.context,
                LinearLayoutManager.HORIZONTAL,
                false
            )
        }
        applyCommonHorizontalSettings(recyclerView, horizontalBias)
    }

    private fun applyCommonHorizontalSettings(
        recyclerView: RecyclerView,
        horizontalBias: Float
    ) {
        recyclerView.setHasFixedSize(true)
        recyclerView.isNestedScrollingEnabled = false
        recyclerView.itemAnimator = null
        val setupTag = "$SCROLL_SETUP_TAG:$horizontalBias"
        if (recyclerView.tag != setupTag) {
            NestedScrollTouchHelper.disambiguateHorizontalScroll(recyclerView, horizontalBias)
            recyclerView.tag = setupTag
        }
    }
}

package com.trama.trama.ui.androidtv.decoration

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.viewholder.TvHeroViewHolder

/**
 * Separación vertical entre filas de Home TV. El Hero (cuando existe, ver
 * [com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter.hasHero]) queda a ras de arriba sin
 * margen -- pensado para full-bleed. Cualquier otra fila lleva [spacingPx] por encima, sea o no la
 * primera: cuando no hay Hero, la fila de canales pasa a ser el ítem 0 pero se trata igual que
 * cualquier fila normal (con su pequeño margen), no como si fuera el Hero.
 */
class TvHomeRowSpacingDecoration(private val spacingPx: Int) : RecyclerView.ItemDecoration() {

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State
    ) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) return
        val isHero = parent.getChildViewHolder(view) is TvHeroViewHolder
        outRect.top = if (isHero) 0 else spacingPx
    }
}

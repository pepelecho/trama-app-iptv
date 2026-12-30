package com.trama.trama.ui.androidtv.adapter

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.ui.androidtv.viewholder.TvSportsMoreTileViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsPillCardViewHolder
import com.trama.trama.ui.content.model.SportsCardItem

/** Fila horizontal de tarjetas de torneo/deporte (pastillas). Con [onMore], el botón «Más» es el
 * PRIMER elemento de la fila, a la izquierda de la primera tarjeta -- igual que en las filas de
 * eventos ([TvSportsEventRowAdapter]), para que todas las filas de Deportes tengan la misma
 * estructura `[Más][tarjeta][tarjeta]…` y sus tarjetas empiecen a la misma altura. */
class TvSportsCardRowAdapter(
    private var items: List<SportsCardItem>,
    private val onClick: (SportsCardItem) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onMore: (() -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val moreOffset: Int get() = if (onMore != null && items.isNotEmpty()) 1 else 0

    override fun getItemViewType(position: Int): Int =
        if (position < moreOffset) VIEW_TYPE_MORE else VIEW_TYPE_CARD

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            VIEW_TYPE_MORE -> TvSportsMoreTileViewHolder.from(
                parent = parent,
                onClick = { onMore?.invoke() },
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                containerHeightPx = parent.resources.getDimensionPixelSize(R.dimen.tv_sports_pill_card_height)
            )
            else -> TvSportsPillCardViewHolder.from(
                parent = parent,
                onClick = onClick,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu
            )
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is TvSportsPillCardViewHolder) holder.bind(items[position - moreOffset])
    }

    override fun getItemCount(): Int = items.size + moreOffset

    fun submitItems(newItems: List<SportsCardItem>) {
        if (newItems == items) return
        val oldDisplay = displayItems()
        items = newItems
        val newDisplay = displayItems()
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldDisplay.size
            override fun getNewListSize(): Int = newDisplay.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                itemKey(oldDisplay[oldPos]) == itemKey(newDisplay[newPos])
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldDisplay[oldPos] == newDisplay[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = Unit
        }, false).dispatchUpdatesTo(this)
    }

    /** Lo que pinta la fila, en orden: «Más» (si lo hay) + tarjetas. */
    private fun displayItems(): List<Any> = if (moreOffset == 1) listOf(MORE_MARKER) + items else items

    private fun itemKey(item: Any): Any = if (item is SportsCardItem) item.type to item.text else item

    companion object {
        /** 0 = pastilla: es el viewType que dimensiona [TvSportsRowSharedPool.cardPool]. */
        private const val VIEW_TYPE_CARD = 0
        const val VIEW_TYPE_MORE = 1
        private const val MORE_MARKER = "more"
    }
}

package com.trama.trama.ui.androidtv.adapter

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.viewholder.TvSearchProgramCardViewHolder
import com.trama.trama.ui.content.model.ProgramItem

/** Fila horizontal de programas EPG del buscador TV. */
class TvSearchProgramRowAdapter(
    private var items: List<ProgramItem>,
    private val onClick: (ProgramItem, View) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.Adapter<TvSearchProgramCardViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvSearchProgramCardViewHolder =
        TvSearchProgramCardViewHolder.from(parent, onClick, onNavigateToTop, onNavigateToMenu)

    override fun onBindViewHolder(holder: TvSearchProgramCardViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun onViewRecycled(holder: TvSearchProgramCardViewHolder) {
        holder.clear()
    }

    override fun getItemCount(): Int = items.size

    fun submitItems(newItems: List<ProgramItem>) {
        if (newItems == items) return
        val oldItems = items
        items = newItems
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos].sourceKey == newItems[newPos].sourceKey
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos] == newItems[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false).dispatchUpdatesTo(this)
    }

    private companion object {
        val PAYLOAD_REBIND = Any()
    }
}

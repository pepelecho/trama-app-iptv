package com.trama.trama.ui.androidtv.catalog

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.ui.androidtv.viewholder.TvPosterCardViewHolder
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomePosterItem

/** Rejilla TV de una categoría ("ver más"). Usa las mismas tarjetas que Home TV. */
class TvCatalogGridAdapter : RecyclerView.Adapter<TvPosterCardViewHolder>() {

    private val items = mutableListOf<HomePosterItem>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvPosterCardViewHolder =
        TvPosterCardViewHolder.from(
            parent = parent,
            onClick = { item ->
                TvCatalogDetailsIntent.create(parent.context, item)?.let(parent.context::startActivity)
            },
            enableRowDpad = false
        )

    override fun onBindViewHolder(holder: TvPosterCardViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: TvPosterCardViewHolder) {
        holder.clearImage()
        super.onViewRecycled(holder)
    }

    fun addItems(newItems: List<CatalogItem>) {
        if (newItems.isEmpty()) return
        val start = items.size
        items.addAll(newItems.map(HomePosterMapper::fromCatalogItem))
        notifyItemRangeInserted(start, newItems.size)
    }

    /** Sustituye el contenido notificando solo las diferencias (listas pequeñas: Mi lista / Historial). */
    fun replaceItems(newItems: List<CatalogItem>) {
        val previous = items.toList()
        val updated = newItems.map(HomePosterMapper::fromCatalogItem)
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = previous.size
            override fun getNewListSize(): Int = updated.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = previous[oldItemPosition]
                val new = updated[newItemPosition]
                return old.kind == new.kind && old.itemId == new.itemId && old.playlistId == new.playlistId
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                previous[oldItemPosition] == updated[newItemPosition]
        })
        items.clear()
        items.addAll(updated)
        diff.dispatchUpdatesTo(this)
    }

    fun clear() {
        val count = items.size
        items.clear()
        if (count > 0) notifyItemRangeRemoved(0, count)
    }
}

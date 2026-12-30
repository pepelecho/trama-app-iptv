package com.trama.trama.ui.androidtv.adapter

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.catalog.TvCatalogDetailsIntent
import com.trama.trama.ui.androidtv.viewholder.TvPosterCardViewHolder
import com.trama.trama.ui.home.model.HomePosterItem

/**
 * Rejilla de pósters de "Mis películas" / "Mis series" en Mi lista TV: las mismas tarjetas que
 * Inicio y "ver más" ([TvPosterCardViewHolder]), sin navegación D-pad de fila (la rejilla la
 * resuelve [com.trama.trama.ui.androidtv.navigation.TvEdgeAwareGridLayoutManager]). OK abre la
 * ficha, que es donde se quita de la lista (botón "Mi lista") -- al volver, la rejilla se recarga.
 *
 * A diferencia de [com.trama.trama.ui.androidtv.catalog.TvCatalogGridAdapter] (solo añade páginas),
 * aquí la lista ENCOGE: DiffUtil para que al desaparecer un póster el foco pase al vecino.
 */
class TvMyListPosterAdapter : RecyclerView.Adapter<TvPosterCardViewHolder>() {

    private var items: List<HomePosterItem> = emptyList()

    fun submitItems(newItems: List<HomePosterItem>) {
        val oldItems = items
        if (oldItems == newItems) return
        items = newItems
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                itemKey(oldItems[oldPos]) == itemKey(newItems[newPos])
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos] == newItems[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false).dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvPosterCardViewHolder =
        TvPosterCardViewHolder.from(
            parent = parent,
            onClick = { item ->
                TvCatalogDetailsIntent.create(parent.context, item)?.let(parent.context::startActivity)
            },
            enableRowDpad = false
        )

    override fun onBindViewHolder(holder: TvPosterCardViewHolder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: TvPosterCardViewHolder) {
        holder.clearImage()
        super.onViewRecycled(holder)
    }

    private fun itemKey(item: HomePosterItem): String =
        item.sourceItem?.let { "${it.kind.name}:${it.id}:${it.playlistId ?: 0L}" } ?: item.title

    private companion object {
        val PAYLOAD_REBIND = Any()
    }
}

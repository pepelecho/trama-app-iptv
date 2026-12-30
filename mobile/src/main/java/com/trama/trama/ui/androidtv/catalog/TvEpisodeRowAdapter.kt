package com.trama.trama.ui.androidtv.catalog

import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.ui.androidtv.viewholder.TvEpisodeCardViewHolder

/** Fila horizontal de episodios de la temporada seleccionada, en la ficha de detalle TV. */
class TvEpisodeRowAdapter(
    private val onPlay: (CatalogEpisode) -> Unit,
    private val progressFor: (CatalogEpisode) -> Float
) : RecyclerView.Adapter<TvEpisodeCardViewHolder>() {

    private var items: List<CatalogEpisode> = emptyList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvEpisodeCardViewHolder =
        TvEpisodeCardViewHolder.from(parent, onPlay)

    override fun onBindViewHolder(holder: TvEpisodeCardViewHolder, position: Int) {
        val episode = items[position]
        holder.bind(episode, progressFor(episode))
    }

    override fun getItemCount(): Int = items.size

    /** Sustitución completa de la fila: notifyDataSetChanged es el correcto aquí (los cambios
     *  puntuales de progreso ya usan notifyItemRangeChanged en [refreshProgressBars]). */
    @SuppressLint("NotifyDataSetChanged")
    fun submitList(newItems: List<CatalogEpisode>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun refreshProgressBars() {
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size)
    }
}

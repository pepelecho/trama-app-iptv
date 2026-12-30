package com.trama.trama.ui.androidtv.adapter

import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.catalog.TvCatalogDetailsIntent
import com.trama.trama.ui.androidtv.catalog.TvCatalogMoreIntent
import com.trama.trama.ui.androidtv.viewholder.TvPosterCardViewHolder
import com.trama.trama.ui.home.model.HomePosterItem

/** Fila horizontal de tarjetas TV. Al pulsar una tarjeta abre la ficha o "ver más". */
class TvPosterRowAdapter(
    private var items: List<HomePosterItem>,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val wrapAtEnd: Boolean = true,
    private val topRowPosition: Int = 1
) : RecyclerView.Adapter<TvPosterCardViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvPosterCardViewHolder =
        TvPosterCardViewHolder.from(
            parent = parent,
            onClick = { item -> openItem(parent, item) },
            onNavigateToTop = onNavigateToTop,
            onNavigateToMenu = onNavigateToMenu,
            wrapAtEnd = wrapAtEnd,
            topRowPosition = topRowPosition
        )

    override fun onBindViewHolder(holder: TvPosterCardViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: TvPosterCardViewHolder) {
        holder.clearImage()
        super.onViewRecycled(holder)
    }

    /** Sustitución completa de la fila: notifyDataSetChanged es el correcto aquí. */
    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<HomePosterItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    private fun openItem(parent: ViewGroup, item: HomePosterItem) {
        val context = parent.context
        when (item.displayType) {
            HomePosterItem.DisplayType.MORE ->
                TvCatalogMoreIntent.create(context, item)?.let(context::startActivity)
            else ->
                TvCatalogDetailsIntent.create(context, item)?.let(context::startActivity)
        }
    }
}

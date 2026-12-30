package com.trama.trama.ui.catalog.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.catalog.CatalogMoreIntent
import com.trama.trama.ui.catalog.model.CatalogItem
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.common.adapter.PosterCardBinder

class CatalogCarouselAdapter(
    private val kind: CatalogKind,
    private var categoryName: String,
    private var categoryId: String,
    private var playlistId: Long? = null,
    private val items: MutableList<CatalogItem>,
    private val watchHistoryRepository: WatchHistoryRepository
) : RecyclerView.Adapter<CatalogCarouselAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.movie_item, parent, false)
        PosterCardBinder.applyAdaptiveCardSize(view)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        if (position == 0) {
            holder.bindMore(categoryName, categoryId)
        } else {
            holder.bind(items[position - 1])
        }
    }

    override fun getItemCount(): Int = items.size + 1

    // Todas las filas de "Cine" comparten un mismo RecycledViewPool (CatalogCarouselRowSharedPool):
    // la misma ImageView física pasa de una categoría a otra al reciclarse. Sin cancelar aquí la
    // carga Glide pendiente, una respuesta tardía de la fila anterior podía pintar la carátula de
    // otra película sobre una tarjeta ya reasignada — mismo patrón ya corregido en CatalogGridAdapter.
    override fun onViewRecycled(holder: ViewHolder) {
        holder.clearImage()
        super.onViewRecycled(holder)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateItems(newItems: List<CatalogItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun updateRow(
        categoryName: String,
        categoryId: String,
        playlistId: Long?,
        newItems: List<CatalogItem>
    ) {
        this.categoryName = categoryName
        this.categoryId = categoryId
        this.playlistId = playlistId
        updateItems(newItems)
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val movieImage: ImageView = itemView.findViewById(R.id.movie_image)
        private val movieTitle: TextView = itemView.findViewById(R.id.movie_title)
        private val movieNumber: TextView = itemView.findViewById(R.id.movie_number)
        private val progressBarContainer: View = itemView.findViewById(R.id.progress_bar_container)
        private val progressBar: View = itemView.findViewById(R.id.progress_bar)

        fun bind(item: CatalogItem) {
            // La respuesta del repositorio manda tal cual (incluido 0f recién borrado del
            // historial) — no se cae a displayProgress(item), que usaría los campos de
            // reanudación embebidos en `item` y podría seguir mostrando progreso obsoleto.
            val progress = watchHistoryRepository.playbackProgressFor(item)
            PosterCardBinder.bind(
                movieTitle,
                movieImage,
                movieNumber,
                progressBarContainer,
                progressBar,
                PosterCardBinder.PosterData(
                    title = item.name,
                    imageUrl = item.cover,
                    rank = item.number,
                    progress = progress
                )
            )

            itemView.setOnClickListener {
                itemView.context.startActivity(CatalogDetailsIntent.create(itemView.context, item))
            }
        }

        fun bindMore(name: String, catId: String) {
            PosterCardBinder.bind(
                movieTitle,
                movieImage,
                movieNumber,
                progressBarContainer,
                progressBar,
                PosterCardBinder.PosterData(
                    title = "",
                    imageUrl = null,
                    showMoreTile = true
                )
            )
            itemView.setOnClickListener {
                itemView.context.startActivity(
                    CatalogMoreIntent.create(
                        context = itemView.context,
                        kind = kind,
                        categoryId = catId,
                        categoryName = name,
                        playlistId = playlistId,
                        // Carrusel de una sección (Películas/Series): el "Más" se acota a su tipo.
                        scopedToKind = true
                    )
                )
            }
        }

        fun clearImage() {
            Glide.with(itemView.context).clear(movieImage)
        }
    }
}

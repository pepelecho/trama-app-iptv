package com.trama.trama.ui.home.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.findFragmentActivity
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.catalog.CatalogMoreIntent
import com.trama.trama.ui.common.adapter.PosterCardBinder
import com.trama.trama.ui.home.model.HomePosterItem

class HomePosterAdapter(
    items: List<HomePosterItem> = emptyList(),
    private val watchHistoryRepository: WatchHistoryRepository? = null
) : RecyclerView.Adapter<HomePosterAdapter.PosterViewHolder>() {

    private val items = items.toMutableList()

    class PosterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.movie_title)
        val image: ImageView = itemView.findViewById(R.id.movie_image)
        val number: TextView = itemView.findViewById(R.id.movie_number)
        val progressBarContainer: View = itemView.findViewById(R.id.progress_bar_container)
        val progressBar: View = itemView.findViewById(R.id.progress_bar)
        val unavailableOverlay: View = itemView.findViewById(R.id.movie_unavailable_overlay)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<HomePosterItem>) {
        if (items == newItems) return
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshProgressBars() {
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PosterViewHolder {
        val itemView = LayoutInflater.from(parent.context)
            .inflate(R.layout.movie_item, parent, false)
        PosterCardBinder.applyAdaptiveCardSize(itemView)
        return PosterViewHolder(itemView)
    }

    override fun onBindViewHolder(holder: PosterViewHolder, position: Int) {
        val item = items[position]
        val progress = resolveProgress(item, holder.itemView.context)
        val showUnavailableOverlay = item.catalogUnavailable
        val posterData = when (item.displayType) {
            HomePosterItem.DisplayType.MORE -> PosterCardBinder.PosterData(
                title = "",
                imageUrl = null,
                showMoreTile = true
            )
            HomePosterItem.DisplayType.RANKED -> PosterCardBinder.PosterData(
                title = item.title,
                imageUrl = item.imageUrl,
                rank = item.rank,
                progress = progress,
                showUnavailableOverlay = showUnavailableOverlay
            )
            HomePosterItem.DisplayType.CONTINUE_WATCHING -> PosterCardBinder.PosterData(
                title = item.title,
                imageUrl = item.imageUrl,
                progress = progress
            )
            HomePosterItem.DisplayType.STANDARD -> PosterCardBinder.PosterData(
                title = item.title,
                imageUrl = item.imageUrl,
                progress = progress
            )
        }
        PosterCardBinder.bind(
            holder.title,
            holder.image,
            holder.number,
            holder.progressBarContainer,
            holder.progressBar,
            posterData,
            holder.unavailableOverlay
        )

        if (item.catalogUnavailable) {
            holder.itemView.isClickable = false
            holder.itemView.setOnClickListener(null)
        } else {
            holder.itemView.isClickable = true
            holder.itemView.setOnClickListener {
                when (item.displayType) {
                    HomePosterItem.DisplayType.MORE -> openCategoryMore(holder, item)
                    else -> openDetails(holder, item)
                }
            }
        }
    }

    override fun getItemCount(): Int = items.size

    /**
     * Cancela la petición Glide pendiente al reciclar la vista
     * — mismo patrón ya usado en `TvGuideAdapter`/`HomeSliderAdapter`, que faltaba
     * aquí. Especialmente relevante porque las filas de Home comparten `CategoryRowSharedPool`
     * entre sí: sin esto, un scroll rápido por varias filas de categoría deja peticiones de
     * red/decodificación en curso para vistas que ya no se ven.
     */
    override fun onViewRecycled(holder: PosterViewHolder) {
        // Un relanzamiento de la Activity (p. ej. rotación de pantalla coincidiendo con salir de
        // esta pantalla) puede destruirla justo mientras el RecyclerView recicla estas vistas —
        // Glide.with() sobre una Activity ya destruida lanza IllegalArgumentException. No hace
        // falta cancelar nada si la vista entera está a punto de desaparecer de todos modos.
        val activity = holder.itemView.context.findFragmentActivity()
        if (activity == null || (!activity.isDestroyed && !activity.isFinishing)) {
            Glide.with(holder.itemView.context).clear(holder.image)
        }
        super.onViewRecycled(holder)
    }

    private fun resolveProgress(item: HomePosterItem, context: Context): Float {
        // La respuesta del repositorio manda tal cual en cuanto hay `sourceItem` que consultar
        // (incluido 0f recién borrado del historial) — no se cae a item.progress en ese caso, que
        // podría seguir siendo el valor obsoleto de antes de borrar.
        val sourceItem = item.sourceItem ?: return item.progress
        val repository = watchHistoryRepository
            ?: TramaApplication.from(context.applicationContext).container.watchHistoryRepository
        return repository.playbackProgressFor(sourceItem)
    }

    private fun openDetails(holder: PosterViewHolder, item: HomePosterItem) {
        val intent = CatalogDetailsIntent.create(holder.itemView.context, item) ?: return
        holder.itemView.context.startActivity(intent)
    }

    private fun openCategoryMore(holder: PosterViewHolder, item: HomePosterItem) {
        val kind = item.kind ?: return
        val categoryId = item.categoryId ?: return
        val categoryName = item.categoryName ?: return
        holder.itemView.context.startActivity(
            CatalogMoreIntent.create(
                context = holder.itemView.context,
                kind = kind,
                categoryId = categoryId,
                categoryName = categoryName,
                playlistId = item.playlistId,
                scopedToKind = item.scopedToKind
            )
        )
    }
}

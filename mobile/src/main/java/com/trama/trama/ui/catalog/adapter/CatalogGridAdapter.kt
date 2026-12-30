package com.trama.trama.ui.catalog.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.catalog.model.CatalogItem
import com.trama.trama.ui.common.adapter.PosterCardBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CatalogGridAdapter(
    initialItems: List<CatalogItem> = emptyList(),
    private val itemLayout: ItemLayout = ItemLayout.GRID_CELL,
    private val watchHistoryRepository: WatchHistoryRepository? = null
) : RecyclerView.Adapter<CatalogGridAdapter.ViewHolder>() {

    enum class ItemLayout {
        GRID_CELL,
        HORIZONTAL
    }

    private val items = initialItems.toMutableList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.movie_item, parent, false)
        view.layoutParams = RecyclerView.LayoutParams(
            if (itemLayout == ItemLayout.GRID_CELL) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        // Solo en modo fila horizontal (sin GridLayoutManager de por medio) el ancho de tarjeta
        // puede crecer de forma independiente sin desajustar el número de columnas de una
        // rejilla — el modo GRID_CELL se deja con el tamaño fijo de siempre.
        if (itemLayout == ItemLayout.HORIZONTAL) {
            PosterCardBinder.applyAdaptiveCardSize(view)
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    /**
     * Cancela la petición Glide pendiente al reciclar la vista
     * — mismo patrón ya usado en `TvGuideAdapter`/`HomeSliderAdapter`, que faltaba
     * aquí. Relevante sobre todo tras paginar "ver más": el usuario puede
     * scrollear por miles de ítems, y sin esto cada vista reciclada seguía cargando su imagen
     * en segundo plano aunque ya no fuera visible.
     */
    override fun onViewRecycled(holder: ViewHolder) {
        holder.clearImage()
        super.onViewRecycled(holder)
    }

    fun addItems(newItems: List<CatalogItem>) {
        val start = items.size
        items.addAll(newItems)
        notifyItemRangeInserted(start, newItems.size)
    }

    // Antes calculaba el diff de forma síncrona en el hilo llamador; ahora se calcula en
    // Dispatchers.Default (fuera del hilo principal) y solo se aplica el resultado
    // (dispatchUpdatesTo) de vuelta en el hilo que suspende esta función. La API pública cambia
    // de sync a suspend, pero ambos llamadores ya se invocan dentro de lifecycleScope.launch.
    suspend fun updateItems(newItems: List<CatalogItem>) {
        val previousItems = items.toList()
        val diff = withContext(Dispatchers.Default) {
            DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = previousItems.size

                    override fun getNewListSize(): Int = newItems.size

                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        previousItems[oldItemPosition].id == newItems[newItemPosition].id

                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        previousItems[oldItemPosition] == newItems[newItemPosition]
                }
            )
        }
        items.clear()
        items.addAll(newItems)
        diff.dispatchUpdatesTo(this)
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val title: TextView = itemView.findViewById(R.id.movie_title)
        private val image: ImageView = itemView.findViewById(R.id.movie_image)
        private val number: TextView = itemView.findViewById(R.id.movie_number)
        private val progressBarContainer: View = itemView.findViewById(R.id.progress_bar_container)
        private val progressBar: View = itemView.findViewById(R.id.progress_bar)

        fun bind(item: CatalogItem) {
            // Si hay repositorio, su respuesta manda tal cual (incluido 0f recién borrado del
            // historial) — no se cae a displayProgress(item) en ese caso, que usaría los campos
            // de reanudación embebidos en `item` y podría seguir mostrando progreso obsoleto.
            val progress = watchHistoryRepository?.playbackProgressFor(item)
                ?: WatchHistoryRepository.displayProgress(item)
            PosterCardBinder.bind(
                title,
                image,
                number,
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

        fun clearImage() {
            Glide.with(itemView.context).clear(image)
        }
    }
}

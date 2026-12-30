package com.trama.trama.ui.home.adapter

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.home.HomeCarouselImageLoader
import com.trama.trama.ui.home.model.HomeCarouselItem

/**
 * `ListAdapter` + `DiffUtil` en vez de `notifyDataSetChanged()`: al sustituir el carrusel anterior
 * por uno recién calculado (docs de la sesión: "no debe notar movimiento en el desplazamiento"),
 * solo se rebindean los ítems que realmente cambiaron y el `LinearLayoutManager` conserva la
 * posición de scroll actual — `notifyDataSetChanged()` fuerza un repintado completo y puede perder
 * el ancla de scroll, justo el salto que se quería evitar.
 */
class HomeCarouselAdapter(
    items: List<HomeCarouselItem> = emptyList()
) : ListAdapter<HomeCarouselItem, HomeCarouselAdapter.CarouselViewHolder>(DiffCallback()) {

    init {
        if (items.isNotEmpty()) submitList(items)
    }

    class CarouselViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.image)
        val title: TextView = view.findViewById(R.id.title)
        val description: TextView = view.findViewById(R.id.description)
        val actionButton: Button = view.findViewById(R.id.actionButton)
    }

    fun submitItems(newItems: List<HomeCarouselItem>) {
        submitList(newItems.toList())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CarouselViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_carousel, parent, false)
        view.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        return CarouselViewHolder(view)
    }

    override fun onBindViewHolder(holder: CarouselViewHolder, position: Int) {
        val item = getItem(position)
        holder.title.text = item.title
        holder.description.text = item.description
        holder.description.visibility = if (item.description.isBlank()) View.GONE else View.VISIBLE

        if (position == 0) PerfTrace.mark("HERO_VIEWHOLDER_BIND") // INSTRUMENTACIÓN TEMPORAL
        HomeCarouselImageLoader.bind(holder.image, item)

        val canOpenDetails = item.hasValidContent()
        holder.actionButton.visibility = if (canOpenDetails) View.VISIBLE else View.GONE

        val openDetails = View.OnClickListener {
            if (!canOpenDetails) return@OnClickListener
            openDetails(holder.itemView.context, item)
        }
        holder.itemView.setOnClickListener(openDetails)
        holder.actionButton.setOnClickListener(openDetails)
    }

    override fun onViewRecycled(holder: CarouselViewHolder) {
        HomeCarouselImageLoader.clear(holder.image)
        super.onViewRecycled(holder)
    }

    private class DiffCallback : DiffUtil.ItemCallback<HomeCarouselItem>() {
        override fun areItemsTheSame(oldItem: HomeCarouselItem, newItem: HomeCarouselItem) =
            oldItem.stableKey() == newItem.stableKey()

        override fun areContentsTheSame(oldItem: HomeCarouselItem, newItem: HomeCarouselItem) =
            oldItem == newItem
    }

    companion object {
        fun openDetails(context: Context, item: HomeCarouselItem) {
            val intent = CatalogDetailsIntent.create(context, item) ?: return
            context.startActivity(intent)
        }
    }
}

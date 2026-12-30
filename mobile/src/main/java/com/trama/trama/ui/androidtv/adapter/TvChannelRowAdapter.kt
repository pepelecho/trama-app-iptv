package com.trama.trama.ui.androidtv.adapter

import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.viewholder.TvChannelCardViewHolder
import com.trama.trama.ui.home.model.HomeSliderItem

/** Fila horizontal de canales en vivo. Al pulsar un canal lanza reproducción en directo. */
class TvChannelRowAdapter(
    private var items: List<HomeSliderItem>,
    private val onChannelClick: (HomeSliderItem) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    /** Ver [TvChannelCardViewHolder]: DERECHA en la última tarjeta cargada. */
    private val onEndReached: (() -> Boolean)? = null
) : RecyclerView.Adapter<TvChannelCardViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvChannelCardViewHolder =
        TvChannelCardViewHolder.from(parent, onChannelClick, onNavigateToTop, onNavigateToMenu, onEndReached)

    override fun onBindViewHolder(holder: TvChannelCardViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun onViewRecycled(holder: TvChannelCardViewHolder) {
        holder.clear()
    }

    override fun getItemCount(): Int = items.size

    /** Sustitución completa de la fila: notifyDataSetChanged es el correcto aquí. */
    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<HomeSliderItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun appendItems(newItems: List<HomeSliderItem>) {
        if (newItems.isEmpty()) return
        val start = items.size
        items = items + newItems
        notifyItemRangeInserted(start, newItems.size)
    }

    /** Sustituye el prefijo (p. ej. primera página ya pintada sin EPG) sin tirar el resto
     * de páginas ni reconstruir la fila. [notifyItemRangeChanged] conserva el foco D-pad. */
    fun updatePrefix(newPrefix: List<HomeSliderItem>) {
        if (newPrefix.isEmpty()) return
        val oldSize = items.size
        items = if (oldSize > newPrefix.size) newPrefix + items.drop(newPrefix.size) else newPrefix
        notifyItemRangeChanged(0, minOf(newPrefix.size, items.size))
    }

    /** Igual que [updatePrefix], pero para un tramo que no está al principio de la fila (p. ej.
     *  el enriquecido EPG de una página cargada más tarde con D-pad, ver
     *  [com.trama.trama.ui.androidtv.fragment.TvHomeFragment.loadMoreLiveChannels]). */
    fun updateRange(startIndex: Int, updatedItems: List<HomeSliderItem>) {
        if (updatedItems.isEmpty() || startIndex >= items.size) return
        items = items.toMutableList().also { list ->
            updatedItems.forEachIndexed { i, item ->
                val pos = startIndex + i
                if (pos < list.size) list[pos] = item
            }
        }
        notifyItemRangeChanged(startIndex, minOf(updatedItems.size, items.size - startIndex))
    }
}

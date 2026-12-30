package com.trama.trama.ui.androidtv.adapter

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.androidtv.viewholder.TvChannelSliderRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsCardRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsEventRowViewHolder
import com.trama.trama.ui.content.model.SportsCardItem
import com.trama.trama.ui.home.model.HomeSliderItem
import kotlinx.coroutines.CoroutineScope

/**
 * Adapter vertical de Deportes en TV: sin Hero (a diferencia de
 * [TvHomeSectionAdapter]), la posición 0 es ya la primera fila de contenido real -- ver
 * [com.trama.trama.ui.androidtv.viewholder.TvSportsEventRowViewHolder.onCardNavigateToTop].
 */
class TvSportsSectionAdapter(
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    private val onChannelClick: (HomeSliderItem) -> Unit,
    private val onCardClick: (SportsCardItem) -> Unit,
    private val onSeeMore: (TvSportsSection.EventRow) -> Unit,
    /** «Más» de las filas de torneos/deportes: rejilla con todas las tarjetas de la fila. */
    private val onSeeMoreCards: (TvSportsSection.CardRow) -> Unit,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onLoadMoreChannels: (() -> Boolean)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var sections: List<TvSportsSection> = emptyList()
    private val eventPool = newTvSportsEventPool()
    private val cardPool = newTvSportsCardPool()
    private var boundChannelRowHolder: TvChannelSliderRowViewHolder? = null

    /**
     * El estado de Deportes se re-emite a menudo (carga progresiva sección a sección, tick de
     * directo, refrescos): con `notifyDataSetChanged()` cada emisión invalidaba TODAS las filas,
     * la tarjeta enfocada perdía su ViewHolder (se "deseleccionaba") y RecyclerView recolocaba el
     * foco en la primera fila que encontraba -- típicamente Torneos/Deportes -- mientras navegabas
     * por Hoy/Mañana. Con DiffUtil las filas que no cambian ni se tocan, y las que cambian se
     * re-enlazan sobre su MISMO ViewHolder (payload), así que el foco se queda donde estaba.
     */
    fun submitSections(newSections: List<TvSportsSection>) {
        val oldSections = sections
        if (oldSections == newSections) return
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldSections.size
            override fun getNewListSize(): Int = newSections.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldSections[oldPos].rowKey() == newSections[newPos].rowKey()
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldSections[oldPos] == newSections[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false)
        sections = newSections
        diff.dispatchUpdatesTo(this)
    }

    private fun TvSportsSection.rowKey(): String = when (this) {
        is TvSportsSection.ChannelSliderRow -> "slider"
        is TvSportsSection.EventRow -> "events:$seeMoreFilter:$seeMoreFilterValue"
        is TvSportsSection.CardRow -> "cards:$filter"
    }

    fun updateChannelPrefix(newPrefix: List<HomeSliderItem>) {
        if (newPrefix.isEmpty()) return
        val index = sections.indexOfFirst { it is TvSportsSection.ChannelSliderRow }
        if (index < 0) return
        val current = sections[index] as TvSportsSection.ChannelSliderRow
        val merged = if (current.items.size > newPrefix.size) {
            newPrefix + current.items.drop(newPrefix.size)
        } else {
            newPrefix
        }
        sections = sections.toMutableList().also { it[index] = current.copy(items = merged) }
        boundChannelRowHolder?.updatePrefix(newPrefix)
    }

    /** Igual que [TvHomeSectionAdapter.updateChannelRange]: sustituye un tramo de canales por su
     * versión con EPG sin re-enlazar la fila entera (no mueve el foco ni el scroll). */
    fun updateChannelRange(startIndex: Int, updatedItems: List<HomeSliderItem>) {
        if (updatedItems.isEmpty()) return
        val index = sections.indexOfFirst { it is TvSportsSection.ChannelSliderRow }
        if (index < 0) return
        val current = sections[index] as TvSportsSection.ChannelSliderRow
        if (startIndex >= current.items.size) return
        val merged = current.items.toMutableList().also { list ->
            updatedItems.forEachIndexed { i, item ->
                val pos = startIndex + i
                if (pos < list.size) list[pos] = item
            }
        }
        sections = sections.toMutableList().also { it[index] = current.copy(items = merged) }
        boundChannelRowHolder?.updateRange(startIndex, updatedItems)
    }

    override fun getItemViewType(position: Int): Int = when (sections[position]) {
        is TvSportsSection.ChannelSliderRow -> VIEW_TYPE_CHANNEL_ROW
        is TvSportsSection.EventRow -> VIEW_TYPE_EVENT_ROW
        is TvSportsSection.CardRow -> VIEW_TYPE_CARD_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            VIEW_TYPE_CHANNEL_ROW -> TvChannelSliderRowViewHolder.from(
                parent = parent,
                onChannelClick = onChannelClick,
                onNavigateToMenu = onNavigateToMenu,
                onLoadMore = onLoadMoreChannels,
                titleRes = R.string.sports_channels_title
            )
            VIEW_TYPE_EVENT_ROW -> TvSportsEventRowViewHolder.from(
                parent = parent,
                reminderManager = reminderManager,
                scope = scope,
                onNavigateToMenu = onNavigateToMenu,
                onSeeMore = onSeeMore,
                cardPool = eventPool
            )
            else -> TvSportsCardRowViewHolder.from(
                parent = parent,
                onClick = onCardClick,
                onSeeMore = onSeeMoreCards,
                onNavigateToMenu = onNavigateToMenu,
                cardPool = cardPool
            )
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val section = sections[position]) {
            is TvSportsSection.ChannelSliderRow -> {
                boundChannelRowHolder = holder as TvChannelSliderRowViewHolder
                holder.bind(section.items)
            }
            is TvSportsSection.EventRow -> (holder as TvSportsEventRowViewHolder).bind(section)
            is TvSportsSection.CardRow -> (holder as TvSportsCardRowViewHolder).bind(section)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder === boundChannelRowHolder) {
            boundChannelRowHolder = null
        }
    }

    override fun getItemCount(): Int = sections.size

    companion object {
        private const val VIEW_TYPE_CHANNEL_ROW = 0
        private const val VIEW_TYPE_EVENT_ROW = 1
        private const val VIEW_TYPE_CARD_ROW = 2
        private val PAYLOAD_REBIND = Any()
    }
}

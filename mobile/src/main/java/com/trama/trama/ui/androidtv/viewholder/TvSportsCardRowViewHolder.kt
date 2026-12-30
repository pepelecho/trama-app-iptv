package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemTvSportsRowBinding
import com.trama.trama.ui.androidtv.adapter.TvSportsCardRowAdapter
import com.trama.trama.ui.androidtv.adapter.TvSportsSection
import com.trama.trama.ui.content.model.SportsCardItem

/** Fila con título + carrusel horizontal `[Más][tarjeta]…` de tarjetas de torneo/deporte: misma
 * estructura que las filas de eventos, para que todas las tarjetas de Deportes empiecen alineadas. */
class TvSportsCardRowViewHolder(
    private val binding: ItemTvSportsRowBinding,
    private val onClick: (SportsCardItem) -> Unit,
    private val onNavigateToMenu: (() -> Unit)? = null,
    /** «Más» al principio de la fila (como en las filas de eventos): abre la rejilla con TODOS
     * los torneos/deportes. `null` = fila sin «Más». */
    private val onSeeMore: ((TvSportsSection.CardRow) -> Unit)? = null,
    /** Pool que comparten las filas de ESTA pantalla. */
    cardPool: RecyclerView.RecycledViewPool? = null
) : RecyclerView.ViewHolder(binding.root) {

    /** Ver [TvSportsEventRowViewHolder.onCardNavigateToTop]: misma comprobación de posición 0. */
    private val onCardNavigateToTop: () -> Boolean = {
        val outerRecyclerView = binding.root.parent as? RecyclerView
        outerRecyclerView?.getChildAdapterPosition(binding.root) == 0
    }

    init {
        binding.rowRecycler.layoutManager = LinearLayoutManager(
            binding.root.context,
            LinearLayoutManager.HORIZONTAL,
            false
        ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
        cardPool?.let(binding.rowRecycler::setRecycledViewPool)
    }

    private var boundSection: TvSportsSection.CardRow? = null

    fun bind(section: TvSportsSection.CardRow) {
        boundSection = section
        binding.rowTitle.text = section.title
        val adapter = binding.rowRecycler.adapter as? TvSportsCardRowAdapter
        if (adapter == null) {
            binding.rowRecycler.adapter = TvSportsCardRowAdapter(
                items = section.items,
                onClick = onClick,
                onNavigateToTop = onCardNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                onMore = onSeeMore?.let { seeMore -> { boundSection?.let(seeMore) } }
            )
        } else {
            adapter.submitItems(section.items)
        }
    }

    companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4

        fun from(
            parent: ViewGroup,
            onClick: (SportsCardItem) -> Unit,
            onNavigateToMenu: (() -> Unit)? = null,
            onSeeMore: ((TvSportsSection.CardRow) -> Unit)? = null,
            cardPool: RecyclerView.RecycledViewPool? = null
        ): TvSportsCardRowViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsRowBinding.inflate(inflater, parent, false)
            return TvSportsCardRowViewHolder(binding, onClick, onNavigateToMenu, onSeeMore, cardPool)
        }
    }
}

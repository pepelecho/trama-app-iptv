package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemTvSportsRowBinding
import com.trama.trama.ui.androidtv.adapter.TvSearchProgramRowAdapter
import com.trama.trama.ui.androidtv.adapter.TvSearchSection
import com.trama.trama.ui.content.model.ProgramItem

/** Fila "Programas" del buscador TV: título + carrusel horizontal de
 * [TvSearchProgramCardViewHolder]. Misma estructura (y mismo layout de fila) que
 * [TvSportsEventRowViewHolder]. */
class TvSearchProgramRowViewHolder(
    private val binding: ItemTvSportsRowBinding,
    private val onProgramClick: (ProgramItem, View) -> Unit,
    private val onNavigateToSearchField: () -> Unit,
    private val onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.ViewHolder(binding.root) {

    /** D-pad UP desde la fila 0: vuelve al campo de búsqueda (la posición real se comprueba en
     * cada pulsación; la fila puede pasar a ser la 0 cuando otra sección se queda sin resultados). */
    private val onCardNavigateToTop: () -> Boolean = {
        val outerRecyclerView = binding.root.parent as? RecyclerView
        val isTopRow = outerRecyclerView?.getChildAdapterPosition(binding.root) == 0
        if (isTopRow) onNavigateToSearchField()
        isTopRow
    }

    init {
        binding.rowRecycler.layoutManager = LinearLayoutManager(
            binding.root.context,
            LinearLayoutManager.HORIZONTAL,
            false
        ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
    }

    fun bind(section: TvSearchSection.ProgramRow) {
        binding.rowTitle.text = section.title
        val adapter = binding.rowRecycler.adapter as? TvSearchProgramRowAdapter
        if (adapter == null) {
            binding.rowRecycler.adapter = TvSearchProgramRowAdapter(
                items = section.items,
                onClick = onProgramClick,
                onNavigateToTop = onCardNavigateToTop,
                onNavigateToMenu = onNavigateToMenu
            )
        } else {
            adapter.submitItems(section.items)
        }
    }

    companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4

        fun from(
            parent: ViewGroup,
            onProgramClick: (ProgramItem, View) -> Unit,
            onNavigateToSearchField: () -> Unit,
            onNavigateToMenu: (() -> Unit)? = null
        ): TvSearchProgramRowViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsRowBinding.inflate(inflater, parent, false)
            return TvSearchProgramRowViewHolder(binding, onProgramClick, onNavigateToSearchField, onNavigateToMenu)
        }
    }
}

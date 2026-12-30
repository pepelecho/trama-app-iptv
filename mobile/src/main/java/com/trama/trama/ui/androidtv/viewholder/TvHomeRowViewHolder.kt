package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemTvHomeCategoryRowBinding
import com.trama.trama.ui.androidtv.adapter.TvHomeSection
import com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter
import com.trama.trama.ui.androidtv.adapter.TvPosterRowAdapter
import com.trama.trama.ui.androidtv.adapter.TvRowSharedPool

/** Fila con título + carrusel horizontal de [com.trama.trama.ui.androidtv.viewholder.TvPosterCardViewHolder]. */
class TvHomeRowViewHolder(
    private val binding: ItemTvHomeCategoryRowBinding,
    private val onNavigateToTop: (() -> Unit)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    /** Posición de la primera fila de contenido cuando la lista NO es un [TvHomeSectionAdapter]
     * (p. ej. el buscador, sin Hero: 0). `null` = se pregunta al [TvHomeSectionAdapter]. */
    private val firstContentRowPosition: Int? = null,
    /** false = DERECHA en la última tarjeta se queda quieta, sin volver a la primera (buscador). */
    private val wrapAtEnd: Boolean = true,
    /** false = las tarjetas de esta fila NO entran en el pool global: cada tarjeta lleva fijado
     * al crearse su comportamiento (fin de fila, fila superior), así que una reciclada desde otra
     * pantalla traería el de allí. El buscador lo desactiva. */
    private val shareCardPool: Boolean = true
) : RecyclerView.ViewHolder(binding.root) {

    /** Solo la primera fila de contenido (justo debajo del Hero) debe devolver el foco al Hero
     * con D-pad UP — se comprueba la posición real en el RecyclerView externo (`rvHome`) en cada
     * pulsación, no una vez al construir: como esta fila se recicla para mostrar secciones
     * distintas según se hace scroll, la posición "de verdad" solo se sabe en el momento. */
    private val onCardNavigateToTop: () -> Boolean = {
        val outerRecyclerView = binding.root.parent as? RecyclerView
        val firstRow = firstContentRowPosition
            ?: (outerRecyclerView?.adapter as? TvHomeSectionAdapter)?.firstContentRowPosition
        val position = outerRecyclerView?.getChildAdapterPosition(binding.root)
        if (firstRow != null && position == firstRow) {
            onNavigateToTop?.invoke()
            true
        } else {
            false
        }
    }

    init {
        binding.rowRecycler.layoutManager = LinearLayoutManager(
            binding.root.context,
            LinearLayoutManager.HORIZONTAL,
            false
        ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
        if (shareCardPool) binding.rowRecycler.setRecycledViewPool(TvRowSharedPool.pool)
        binding.rowRecycler.setItemViewCacheSize(ROW_PREFETCH_ITEM_COUNT)
    }

    fun bind(section: TvHomeSection.PosterRow) {
        binding.rowTitle.text = section.title
        binding.rowTmdbLogo.isVisible = section.showTmdbLogo
        val adapter = binding.rowRecycler.adapter as? TvPosterRowAdapter
        if (adapter == null) {
            binding.rowRecycler.adapter = TvPosterRowAdapter(
                items = section.items,
                onNavigateToTop = onCardNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                wrapAtEnd = wrapAtEnd,
                topRowPosition = firstContentRowPosition ?: 1
            )
        } else {
            adapter.submitItems(section.items)
        }
    }

    companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4

        fun from(
            parent: ViewGroup,
            onNavigateToTop: (() -> Unit)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            firstContentRowPosition: Int? = null,
            wrapAtEnd: Boolean = true,
            shareCardPool: Boolean = true
        ): TvHomeRowViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvHomeCategoryRowBinding.inflate(inflater, parent, false)
            return TvHomeRowViewHolder(
                binding, onNavigateToTop, onNavigateToMenu, firstContentRowPosition, wrapAtEnd, shareCardPool
            )
        }
    }
}

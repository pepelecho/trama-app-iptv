package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.databinding.ItemTvSportsPillCardBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.content.model.SportsCardItem

/** Tarjeta de torneo/deporte (pastilla con icono + texto) para las filas horizontales de
 * Deportes en TV -- mismo contenido que [com.trama.trama.ui.content.adapter.SportsCardAdapter]
 * (móvil), con foco/D-pad propios de TV en vez de touch. */
class TvSportsPillCardViewHolder(
    private val binding: ItemTvSportsPillCardBinding,
    private val onClick: (SportsCardItem) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onEndReached: (() -> Boolean)? = null,
    /** false para usar la tarjeta en una rejilla plana ("ver más" de torneos/deportes), donde la
     * navegación D-pad la resuelve el foco por defecto del GridLayoutManager -- igual que
     * [TvSportsEventCardViewHolder] y [TvPosterCardViewHolder]. */
    enableRowDpad: Boolean = true
) : RecyclerView.ViewHolder(binding.root) {

    private var boundItem: SportsCardItem? = null

    init {
        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
        binding.root.setOnClickListener { boundItem?.let(onClick) }
        if (enableRowDpad) binding.root.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                onEndReached = onEndReached,
                topRowPosition = 0
            )
        }
    }

    fun bind(item: SportsCardItem) {
        boundItem = item
        binding.cardText.text = item.text
        binding.cardView.setBackgroundResource(
            if (item.type == "torneo") R.drawable.gradient_blue else R.drawable.gradient_green
        )
    }

    companion object {
        /** 3 %: unos 5dp por lado, menos que el margen entre tarjetas, para no pisar a la vecina. */
        private const val FOCUS_SCALE = 1.03f
        private const val FOCUS_ANIM_DURATION_MS = 110L

        fun from(
            parent: ViewGroup,
            onClick: (SportsCardItem) -> Unit,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            onEndReached: (() -> Boolean)? = null,
            enableRowDpad: Boolean = true
        ): TvSportsPillCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsPillCardBinding.inflate(inflater, parent, false)
            return TvSportsPillCardViewHolder(
                binding,
                onClick,
                onNavigateToTop,
                onNavigateToMenu,
                onEndReached,
                enableRowDpad
            )
        }
    }
}

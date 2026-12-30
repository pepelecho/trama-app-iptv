package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemTvSportsMoreTileBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation

/** Botón «Más» de una fila de eventos de Deportes en TV (imagen more_2, sin texto; OK abre la
 * lista completa de la fila, "ver más"): primer elemento del carrusel (posición 0, a la
 * IZQUIERDA del primer evento), así que D-pad IZQUIERDA desde él va al rail y DERECHA al primer
 * evento -- lo resuelve [TvDpadNavigation.handleHorizontalRowKey] por posición, igual que en las
 * tarjetas. */
class TvSportsMoreTileViewHolder(
    private val binding: ItemTvSportsMoreTileBinding,
    private val onClick: () -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.ViewHolder(binding.root) {

    init {
        binding.moreButton.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
        binding.moreButton.setOnClickListener { onClick() }
        binding.moreButton.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                topRowPosition = 0
            )
        }
    }

    companion object {
        private const val FOCUS_SCALE = 1.06f
        private const val FOCUS_ANIM_DURATION_MS = 110L

        fun from(
            parent: ViewGroup,
            onClick: () -> Unit,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            /** Alto del contenedor = alto de las tarjetas de la fila, para que «Más» quede centrado
             * respecto a ellas. `null` = el del layout (tarjeta de evento); las filas de
             * torneos/deportes pasan el de su tarjeta, más baja, para no estirar la fila. */
            containerHeightPx: Int? = null
        ): TvSportsMoreTileViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsMoreTileBinding.inflate(inflater, parent, false)
            if (containerHeightPx != null) {
                binding.root.layoutParams = binding.root.layoutParams.apply { height = containerHeightPx }
            }
            return TvSportsMoreTileViewHolder(binding, onClick, onNavigateToTop, onNavigateToMenu)
        }
    }
}

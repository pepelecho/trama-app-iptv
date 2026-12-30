package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemTvSportsEmptyTileBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation

/** Panel "No hay eventos disponibles" de una fila de eventos vacía de Deportes en TV. Único
 * elemento de su carrusel: sin acción propia, solo recibe foco para que ↑/↓ crucen la sección e
 * IZQUIERDA vaya al rail, con la misma navegación que las tarjetas. */
class TvSportsEmptyTileViewHolder(
    binding: ItemTvSportsEmptyTileBinding,
    onNavigateToTop: (() -> Boolean)? = null,
    onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.ViewHolder(binding.root) {

    init {
        binding.emptyPanel.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                // Único elemento: DERECHA se consume sin "dar la vuelta" sobre sí mismo.
                onEndReached = { true },
                topRowPosition = 0
            )
        }
    }

    companion object {
        fun from(
            parent: ViewGroup,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null
        ): TvSportsEmptyTileViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsEmptyTileBinding.inflate(inflater, parent, false)
            return TvSportsEmptyTileViewHolder(binding, onNavigateToTop, onNavigateToMenu)
        }
    }
}

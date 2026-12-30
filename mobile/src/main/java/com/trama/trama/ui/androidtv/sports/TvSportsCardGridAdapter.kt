package com.trama.trama.ui.androidtv.sports

import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.viewholder.TvSportsPillCardViewHolder
import com.trama.trama.ui.content.model.SportsCardItem

/** Rejilla TV del «Más» de Torneos / Deportes: TODAS las tarjetas de la fila, con la misma
 * tarjeta y el mismo tamaño que en la pantalla de Deportes, sin navegación D-pad de fila (la
 * resuelve el foco por defecto del GridLayoutManager) -- ver [TvSportsMoreGridAdapter], su
 * equivalente para eventos. */
class TvSportsCardGridAdapter(
    private val items: List<SportsCardItem>,
    private val onClick: (SportsCardItem) -> Unit
) : RecyclerView.Adapter<TvSportsPillCardViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvSportsPillCardViewHolder =
        TvSportsPillCardViewHolder.from(parent = parent, onClick = onClick, enableRowDpad = false)

    override fun onBindViewHolder(holder: TvSportsPillCardViewHolder, position: Int) =
        holder.bind(items[position])

    override fun getItemCount(): Int = items.size
}

package com.trama.trama.ui.androidtv.sports

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.androidtv.viewholder.TvSportsEventCardViewHolder
import com.trama.trama.ui.content.model.SportsEvent
import kotlinx.coroutines.CoroutineScope

/** Rejilla TV de "ver más" de una fila de eventos deportivos -- misma tarjeta, con el MISMO tamaño
 * y estilo (no se encoge a la celda: [TvSportsMoreActivity] calcula cuántas caben) que las filas de la
 * pantalla principal ([com.trama.trama.ui.androidtv.adapter.TvSportsEventRowAdapter]), sin
 * navegación D-pad de fila (la resuelve el foco por defecto del GridLayoutManager). */
class TvSportsMoreGridAdapter(
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    /** Solo Mi lista: la tarjeta rellena el ancho de su celda (más ancha, misma altura y diseño). Por
     *  defecto `false`: el resto de usos (pantalla "Más") conservan el ancho fijo de siempre. */
    private val fillCellWidth: Boolean = false,
    /** Solo Mi lista: margen inferior EXTRA (px) de los elementos pegados al borde de abajo de la
     *  tarjeta (aviso, "ver", EN DIRECTO). Por defecto 0: Deportes y "Más" no cambian. */
    private val extraBottomInsetPx: Int = 0
) : RecyclerView.Adapter<TvSportsEventCardViewHolder>() {

    private val events = mutableListOf<SportsEvent>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvSportsEventCardViewHolder {
        val holder = TvSportsEventCardViewHolder.from(
            parent = parent,
            reminderManager = reminderManager,
            scope = scope,
            enableRowDpad = false
        )
        if (fillCellWidth) {
            // Solo el ancho: la altura, los márgenes y el contenido de la tarjeta no cambian.
            holder.itemView.layoutParams = holder.itemView.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        }
        if (extraBottomInsetPx > 0) {
            // Solo los elementos anclados abajo; el resto del contenido y la altura no se tocan.
            for (id in intArrayOf(R.id.reminderIndicator, R.id.viewButton, R.id.liveNow)) {
                val view = holder.itemView.findViewById<View>(id) ?: continue
                val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                params.bottomMargin += extraBottomInsetPx
                view.layoutParams = params
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: TvSportsEventCardViewHolder, position: Int) {
        holder.bind(events[position])
    }

    override fun onViewRecycled(holder: TvSportsEventCardViewHolder) {
        holder.clear()
    }

    override fun getItemCount(): Int = events.size

    /** Sustitución completa de la rejilla: notifyDataSetChanged es el correcto aquí. */
    @SuppressLint("NotifyDataSetChanged")
    fun submitEvents(newEvents: List<SportsEvent>) {
        events.clear()
        events.addAll(newEvents)
        notifyDataSetChanged()
    }
}

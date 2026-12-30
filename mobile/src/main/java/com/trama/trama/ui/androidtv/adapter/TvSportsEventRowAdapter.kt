package com.trama.trama.ui.androidtv.adapter

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.androidtv.viewholder.TvSportsEmptyTileViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsEventCardViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsMoreTileViewHolder
import com.trama.trama.ui.content.model.SportsEvent
import kotlinx.coroutines.CoroutineScope

/** Fila horizontal de tarjetas de evento deportivo. Con [onMore], el botón «Más» es el PRIMER
 * elemento de la fila (posición 0, a la IZQUIERDA del primer evento): `[Más][Evento 1][Evento 2]…`
 * -- a propósito distinto de móvil ("ver más" en la cabecera) y nunca al final de la fila.
 *
 * Sin eventos, la fila es un único panel "No hay eventos disponibles" (igual que móvil en "Ahora
 * en directo" y "Destacados", que se muestran aunque estén vacías). Va DENTRO del carrusel y es
 * focusable para que la navegación D-pad entre filas, que enfoca elementos de `rowRecycler`, no
 * se quede atascada al cruzar una sección vacía. */
class TvSportsEventRowAdapter(
    private var events: List<SportsEvent>,
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onMore: (() -> Unit)? = null,
    /** false = DERECHA en el último evento se queda quieto en vez de volver al principio. */
    private val wrapAtEnd: Boolean = true
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val moreOffset: Int get() = if (onMore != null && events.isNotEmpty()) 1 else 0

    override fun getItemViewType(position: Int): Int = when {
        events.isEmpty() -> VIEW_TYPE_EMPTY
        position < moreOffset -> VIEW_TYPE_MORE
        else -> VIEW_TYPE_EVENT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            VIEW_TYPE_MORE -> TvSportsMoreTileViewHolder.from(
                parent = parent,
                onClick = { onMore?.invoke() },
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu
            )
            VIEW_TYPE_EMPTY -> TvSportsEmptyTileViewHolder.from(
                parent = parent,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu
            )
            else -> TvSportsEventCardViewHolder.from(
                parent = parent,
                reminderManager = reminderManager,
                scope = scope,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                // "Fin alcanzado, ya gestionado": TvDpadNavigation consume la pulsación sin moverse.
                onEndReached = if (wrapAtEnd) null else { { true } }
            )
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is TvSportsEventCardViewHolder) holder.bind(events[position - moreOffset])
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is TvSportsEventCardViewHolder) holder.clear()
    }

    override fun getItemCount(): Int = if (events.isEmpty()) 1 else events.size + moreOffset

    /** DiffUtil en vez de `notifyDataSetChanged()`: el tick de directo cambia eventos sueltos
     * (empieza/acaba uno, cambia `isLive`) y no debe tirar el ViewHolder de la tarjeta enfocada
     * -- los cambios se re-enlazan sobre el mismo ViewHolder (payload) y el foco no se mueve. */
    fun submitEvents(newEvents: List<SportsEvent>) {
        if (newEvents == events) return
        val oldItems = displayItems()
        events = newEvents
        val newItems = displayItems()
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                itemKey(oldItems[oldPos]) == itemKey(newItems[newPos])
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos] == newItems[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false).dispatchUpdatesTo(this)
    }

    /** Lo que pinta la fila, en orden: panel vacío, o «Más» + eventos. */
    private fun displayItems(): List<Any> = when {
        events.isEmpty() -> listOf(EMPTY_MARKER)
        moreOffset == 1 -> listOf(MORE_MARKER) + events
        else -> events
    }

    private fun itemKey(item: Any): Any =
        if (item is SportsEvent) item.eventId ?: "${item.name}|${item.startTimeMs}" else item

    companion object {
        /** 0 = tarjeta de evento: es el viewType que dimensiona [TvSportsRowSharedPool.eventPool]. */
        private const val VIEW_TYPE_EVENT = 0
        const val VIEW_TYPE_MORE = 1
        const val VIEW_TYPE_EMPTY = 2
        private const val MORE_MARKER = "more"
        private const val EMPTY_MARKER = "empty"
        private val PAYLOAD_REBIND = Any()
    }
}

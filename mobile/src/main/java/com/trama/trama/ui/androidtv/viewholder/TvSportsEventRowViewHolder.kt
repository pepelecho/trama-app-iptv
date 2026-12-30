package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.databinding.ItemTvSportsRowBinding
import com.trama.trama.ui.androidtv.adapter.TvSportsEventRowAdapter
import com.trama.trama.ui.androidtv.adapter.TvSportsRowSharedPool
import com.trama.trama.ui.androidtv.adapter.TvSportsSection
import kotlinx.coroutines.CoroutineScope

/** Fila con título + carrusel horizontal `[Más][Evento 1][Evento 2]…`: el botón «Más» (opcional)
 * es el primer elemento del propio carrusel, a la izquierda de los eventos -- no va en la cabecera. */
class TvSportsEventRowViewHolder(
    private val binding: ItemTvSportsRowBinding,
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onSeeMore: ((TvSportsSection.EventRow) -> Unit)? = null,
    /** D-pad UP desde la fila 0 cuando SÍ hay algo por encima de la lista (p. ej. el campo del
     * buscador). `null` (Deportes) = no hay nada: la pulsación se consume sin moverse. */
    private val onNavigateAboveTop: (() -> Unit)? = null,
    /** false = DERECHA en el último evento se queda quieto, sin volver al primero (buscador). */
    private val wrapAtEnd: Boolean = true,
    /** false = las tarjetas de esta fila NO entran en el pool global: cada tarjeta lleva fijado
     * al crearse su comportamiento (fin de fila, fila superior), así que una reciclada desde otra
     * pantalla traería el de allí. El buscador lo desactiva. */
    private val shareCardPool: Boolean = true
) : RecyclerView.ViewHolder(binding.root) {

    private var boundSection: TvSportsSection.EventRow? = null

    /** Sin Hero en esta pantalla: la fila 0 SÍ es contenido real -- D-pad UP desde ahí debe
     * quedar consumido sin moverse (no hay nada por encima), no delegar en la búsqueda de foco
     * por defecto de Android. Mismo patrón que
     * [TvHomeRowViewHolder.onCardNavigateToTop], pero comprobando la posición 0 directamente en
     * vez de un offset de Hero. */
    private val onCardNavigateToTop: () -> Boolean = {
        val outerRecyclerView = binding.root.parent as? RecyclerView
        val isTopRow = outerRecyclerView?.getChildAdapterPosition(binding.root) == 0
        if (isTopRow) onNavigateAboveTop?.invoke()
        isTopRow
    }

    init {
        binding.rowRecycler.layoutManager = LinearLayoutManager(
            binding.root.context,
            LinearLayoutManager.HORIZONTAL,
            false
        ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
        if (shareCardPool) binding.rowRecycler.setRecycledViewPool(TvSportsRowSharedPool.eventPool)
    }

    fun bind(section: TvSportsSection.EventRow) {
        boundSection = section
        binding.rowTitle.text = section.title
        binding.rowNotice.text = section.notice
        val noticeVisibility = if (section.notice.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.rowNotice.visibility = noticeVisibility
        binding.rowNoticeIcon.visibility = noticeVisibility
        val adapter = binding.rowRecycler.adapter as? TvSportsEventRowAdapter
        if (adapter == null) {
            binding.rowRecycler.adapter = TvSportsEventRowAdapter(
                events = section.events,
                reminderManager = reminderManager,
                scope = scope,
                onNavigateToTop = onCardNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                onMore = onSeeMore?.let { seeMore -> { boundSection?.let(seeMore) } },
                wrapAtEnd = wrapAtEnd
            )
        } else {
            adapter.submitEvents(section.events)
        }
    }

    companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4

        fun from(
            parent: ViewGroup,
            reminderManager: ReminderManager,
            scope: CoroutineScope,
            onNavigateToMenu: (() -> Unit)? = null,
            onSeeMore: ((TvSportsSection.EventRow) -> Unit)? = null,
            onNavigateAboveTop: (() -> Unit)? = null,
            wrapAtEnd: Boolean = true,
            shareCardPool: Boolean = true
        ): TvSportsEventRowViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsRowBinding.inflate(inflater, parent, false)
            return TvSportsEventRowViewHolder(
                binding, reminderManager, scope, onNavigateToMenu, onSeeMore, onNavigateAboveTop, wrapAtEnd, shareCardPool
            )
        }
    }
}

package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.databinding.ItemTvHomeCategoryRowBinding
import com.trama.trama.ui.androidtv.adapter.TvChannelRowAdapter
import com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.home.model.HomeSliderItem

/** Fila de canales en vivo. Reutiliza el mismo layout de fila que las de pósters (título +
 * RecyclerView horizontal), solo cambia el adapter interno.
 *
 * No comparte [com.trama.trama.ui.androidtv.adapter.TvRowSharedPool] con las filas de pósters:
 * ese pool indexa por `viewType`, y ni este adapter ni [TvChannelRowAdapter] lo sobrescriben
 * (ambos son 0 por defecto) — compartir el pool entre dos ViewHolder distintos con el mismo
 * viewType implícito provocaba un `ClassCastException` al reciclar una vista de canal como si
 * fuera una tarjeta de póster. Solo hay una fila de canales en Home, así que no hay beneficio
 * real en compartir pool aquí de todos modos — se usa el pool propio por defecto del RecyclerView.
 */
class TvChannelSliderRowViewHolder(
    private val binding: ItemTvHomeCategoryRowBinding,
    private val onChannelClick: (HomeSliderItem) -> Unit,
    private val onNavigateToTop: (() -> Unit)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    /** Cerca del final de la fila (scroll) o al llegar a la última tarjeta con D-pad DERECHA:
     * pide la siguiente página de canales. Devuelve true si quedan más páginas por cargar (y ya
     * disparó su carga), lo que le dice a [TvDpadNavigation.handleHorizontalRowKey] que NO haga
     * wrap-around a la primera tarjeta mientras esa página todavía está cargando. */
    private val onLoadMore: (() -> Boolean)? = null,
    /** Título de la fila -- por defecto el de Home ("En antena ahora"); la pantalla de Deportes
     * reutiliza este ViewHolder para su propio slider de canales con un título distinto. */
    @StringRes private val titleRes: Int = R.string.home_now_on_air
) : RecyclerView.ViewHolder(binding.root) {

    /** Ver [com.trama.trama.ui.androidtv.viewholder.TvHomeRowViewHolder.onCardNavigateToTop]:
     * misma comprobación de posición real, esta fila también puede reciclarse. */
    private val onCardNavigateToTop: () -> Boolean = {
        val outerRecyclerView = binding.root.parent as? RecyclerView
        val adapter = outerRecyclerView?.adapter as? TvHomeSectionAdapter
        val position = outerRecyclerView?.getChildAdapterPosition(binding.root)
        if (adapter != null && position == adapter.firstContentRowPosition) {
            onNavigateToTop?.invoke()
            true
        } else {
            false
        }
    }

    init {
        binding.rowTitle.setText(titleRes)
        binding.rowTmdbLogo.isVisible = false
        binding.rowRecycler.layoutManager = LinearLayoutManager(
            binding.root.context,
            LinearLayoutManager.HORIZONTAL,
            false
        ).apply { initialPrefetchItemCount = ROW_PREFETCH_ITEM_COUNT }
        binding.rowRecycler.setItemViewCacheSize(ROW_VIEW_CACHE_SIZE)
        binding.rowRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dx <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = recyclerView.adapter?.itemCount ?: 0
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - HomeLiveRepository.SLIDER_LOAD_MORE_THRESHOLD_TV) {
                    onLoadMore?.invoke()
                }
            }
        })
    }

    fun bind(items: List<HomeSliderItem>) {
        val adapter = binding.rowRecycler.adapter as? TvChannelRowAdapter
        if (adapter == null) {
            binding.rowRecycler.adapter = TvChannelRowAdapter(
                items = items,
                onChannelClick = onChannelClick,
                onNavigateToTop = onCardNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                onEndReached = onLoadMore
            )
        } else {
            adapter.submitItems(items)
        }
    }

    /** Añade una página más de canales sin reconstruir la fila entera (ver
     * [com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter.appendChannelItems]). Si el
     * usuario se había quedado esperando en la última tarjeta (la pulsación DERECHA que disparó
     * esta carga se consumió sin moverse, ver [TvDpadNavigation.handleHorizontalRowKey]), al
     * llegar los canales nuevos el foco avanza solo a la primera tarjeta nueva — así no hace
     * falta una segunda pulsación para continuar navegando. */
    fun appendItems(newItems: List<HomeSliderItem>) {
        val adapter = binding.rowRecycler.adapter as? TvChannelRowAdapter ?: return
        if (newItems.isEmpty()) return
        val focusedPos = binding.rowRecycler.focusedChild?.let {
            binding.rowRecycler.findContainingViewHolder(it)?.bindingAdapterPosition
        }
        val wasWaitingAtEnd = isFocusOnLastItem(adapter)
        val insertStart = adapter.itemCount
        TramaLog.d(
            "TvChannelSliderRow",
            "DIAG appendItems newItems=${newItems.size} insertStart=$insertStart focusedPos=$focusedPos wasWaitingAtEnd=$wasWaitingAtEnd"
        )
        adapter.appendItems(newItems)
        if (wasWaitingAtEnd) {
            TvDpadNavigation.focusRowItem(binding.rowRecycler, from = insertStart - 1, to = insertStart)
        }
    }

    fun updatePrefix(newPrefix: List<HomeSliderItem>) {
        val adapter = binding.rowRecycler.adapter as? TvChannelRowAdapter ?: return
        adapter.updatePrefix(newPrefix)
    }

    /** Ver [com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter.updateChannelRange]: una
     *  página enriquecida que no está al principio de la fila (p. ej. tras paginar con D-pad). */
    fun updateRange(startIndex: Int, updatedItems: List<HomeSliderItem>) {
        val adapter = binding.rowRecycler.adapter as? TvChannelRowAdapter ?: return
        adapter.updateRange(startIndex, updatedItems)
    }

    private fun isFocusOnLastItem(adapter: TvChannelRowAdapter): Boolean {
        val focused = binding.rowRecycler.focusedChild ?: return false
        val holder = binding.rowRecycler.findContainingViewHolder(focused) ?: return false
        return holder.bindingAdapterPosition == adapter.itemCount - 1
    }

    companion object {
        private const val ROW_PREFETCH_ITEM_COUNT = 4
        /** Cuántas tarjetas fuera de pantalla se mantienen ya vinculadas (sin volver a pasar por
         * onBindViewHolder) antes de reciclarlas al pool compartido. Con un valor pequeño, D-pad
         * muy rápido (varias pulsaciones por segundo, cada una con su propio
         * smoothScrollToPosition/scrollToPosition en vuelo) puede hacer que RecyclerView recicle
         * y REVINCULE a otra posición la MISMA tarjeta que en ese instante tiene el foco de
         * Android — el foco es propiedad de la View física, no de la posición lógica del
         * adapter, así que ese "robo" es invisible hasta la siguiente pulsación, que lee
         * bindingAdapterPosition y encuentra una posición muy anterior (confirmado con logs:
         * tras agotar los reintentos buscando una posición, la siguiente pulsación reportaba una
         * posición muy anterior sin que nada la moviera ahí). Cubrir una página entera de margen
         * (SLIDER_PAGE_SIZE) mantiene la tarjeta activa fuera de riesgo de reciclarse mientras el
         * usuario sigue navegando por ella. */
        private const val ROW_VIEW_CACHE_SIZE = HomeLiveRepository.SLIDER_PAGE_SIZE * 2

        fun from(
            parent: ViewGroup,
            onChannelClick: (HomeSliderItem) -> Unit,
            onNavigateToTop: (() -> Unit)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            onLoadMore: (() -> Boolean)? = null,
            @StringRes titleRes: Int = R.string.home_now_on_air
        ): TvChannelSliderRowViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvHomeCategoryRowBinding.inflate(inflater, parent, false)
            return TvChannelSliderRowViewHolder(
                binding,
                onChannelClick,
                onNavigateToTop,
                onNavigateToMenu,
                onLoadMore,
                titleRes
            )
        }
    }
}

package com.trama.trama.ui.androidtv.adapter

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListUpdateCallback
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.ui.androidtv.viewholder.TvChannelSliderRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvHeroViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvHomeRowViewHolder
import com.trama.trama.ui.home.model.HomeCarouselItem
import com.trama.trama.ui.home.model.HomeSliderItem

/**
 * Adapter vertical de la Home TV: posición 0 es el Hero cuando hay películas/series que mostrar
 * ([hasHero]) -- si no, no ocupa ningún ítem y la primera fila pasa a ser la posición 0 de verdad.
 * El resto son filas ([TvHomeSection]) de canales en vivo o de pósters. `submitSections` sustituye
 * de golpe las filas "fijas" (slider, TMDB, recién añadidos, continuar viendo, mi lista);
 * `appendSections` va añadiendo al final las filas de categoría paginadas sin reconstruir las
 * anteriores.
 */
class TvHomeSectionAdapter(
    private val onPlayClick: (HomeCarouselItem) -> Unit,
    private val onChannelClick: (HomeSliderItem) -> Unit,
    /** D-pad UP desde la primera fila sin nada focusable por encima: quien construye este
     * adapter ([com.trama.trama.ui.androidtv.fragment.TvHomeFragment]) decide cómo volver al
     * Hero (hace scroll a la posición 0 y le pide el foco). */
    private val onNavigateToTop: (() -> Unit)? = null,
    /** D-pad LEFT desde el Hero o el primer ítem de una fila: abre el rail. */
    private val onNavigateToMenu: (() -> Unit)? = null,
    /** Tras avanzar el Hero con D-pad RIGHT (p. ej. reiniciar autoplay y recuperar foco). */
    private val onHeroAdvanced: (() -> Unit)? = null,
    /** Cerca del final de la fila de canales, o al llegar a la última tarjeta con D-pad DERECHA:
     * pide la siguiente página al Fragment. Ver [TvChannelSliderRowViewHolder]. */
    private val onLoadMoreChannels: (() -> Boolean)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val posterPool = newTvRowPool()

    private var heroItems: List<HomeCarouselItem> = emptyList()
    private var heroIndex: Int = 0
    private var sections: List<TvHomeSection> = emptyList()
    /** ViewHolder de la fila de canales actualmente en pantalla (o null si no está vinculada).
     * [appendChannelItems] escribe directamente en él en vez de pasar por notifyItemChanged: ese
     * camino obligaba a un relayout de la lista vertical que, en la práctica, desplazaba el foco
     * varias posiciones hacia atrás dentro de la fila horizontal. */
    private var boundChannelRowHolder: TvChannelSliderRowViewHolder? = null

    /** Sin películas/series (p. ej. solo hay listas de TV), el Hero no ocupa ningún ítem del
     * adapter -- no basta con ocultar su vista: RecyclerView/LinearLayoutManager no colapsa el
     * espacio de un ítem en GONE como sí hace un ViewGroup normal, seguía reservando su alto
     * medido completo (match_parent) aunque no se viera nada. Quitándolo del todo, la fila de
     * canales pasa a ser el ítem 0 de verdad. */
    private val hasHero: Boolean get() = heroItems.isNotEmpty()
    private val heroOffset: Int get() = if (hasHero) 1 else 0

    /** Posición real de la primera fila de contenido (justo después del Hero si existe) --
     * expuesta para que los ViewHolders de fila sepan cuándo D-pad UP debe volver al Hero sin
     * hardcodear una posición fija (antes asumían siempre 1, y con el Hero ahora condicional esa
     * fila puede ser la posición 0 de verdad). */
    val firstContentRowPosition: Int get() = heroOffset

    fun submitHero(items: List<HomeCarouselItem>) {
        val hadHero = hasHero
        heroItems = items
        if (heroIndex >= items.size) heroIndex = 0
        when {
            hadHero && hasHero -> notifyItemChanged(HERO_POSITION)
            hadHero && !hasHero -> notifyItemRemoved(HERO_POSITION)
            !hadHero && hasHero -> notifyItemInserted(HERO_POSITION)
            else -> Unit
        }
    }

    fun advanceHero() {
        if (heroItems.size <= 1) return
        heroIndex = (heroIndex + 1) % heroItems.size
        notifyItemChanged(HERO_POSITION)
    }

    /** D-pad RIGHT en el Hero: siguiente slide (al final vuelve al primero). */
    private fun advanceHeroFromDpad() {
        advanceHero()
        onHeroAdvanced?.invoke()
    }

    /**
     * BUGFIX (2026-09-16, auditoría Perfetto "arranque Home"): `applyFixedRows()` en
     * [com.trama.trama.ui.androidtv.fragment.TvHomeFragment] reconstruye esta lista de filas
     * desde cero cada vez que llega una fuente de datos (caché, canales+TMDB+preview reales,
     * cambios de Mi lista/historial) y vuelve a llamar aquí -- 2-3 veces seguidas durante el
     * arranque, casi siempre con el mismo contenido para la mayoría de filas. Con
     * `notifyDataSetChanged()` (versión anterior) RecyclerView no tiene forma de saber que una
     * fila es "la misma de antes": trata TODAS las filas visibles como potencialmente inválidas y
     * fuerza su recreación completa (`onCreateViewHolder` -> `inflate` de su layout, que a su vez
     * arrastra la creación de su RecyclerView horizontal interno) en cada llamada, aunque el
     * contenido no haya cambiado. El Perfetto de un arranque en frío mostró justo esto: dos
     * `Choreographer#doFrame` de más de 1s cada uno, dominados por `RV OnLayout`/`RV CreateView`
     * repitiendo la creación de las mismas ~8 filas dos veces seguidas -- y ocurriendo justo
     * cuando `PlayerActivity` está arrancando en paralelo, robándole tiempo de CPU del hilo
     * principal.
     *
     * [DiffUtil] compara la lista vieja con la nueva (aquí, unas pocas filas: coste
     * insignificante) y solo notifica los cambios REALES -- si dos llamadas seguidas traen el
     * mismo contenido, esta función no dispara ninguna notificación y RecyclerView no toca ni un
     * solo ViewHolder. Mismo contenido, mismo orden, mismos datos; los métodos ya existentes
     * ([updateSectionAt], [insertSectionAt], [removeSectionAt]) ya usaban notificaciones dirigidas
     * en vez de `notifyDataSetChanged()` -- este cambio solo alinea `submitSections()` con ese
     * mismo patrón ya establecido en esta clase.
     */
    fun submitSections(newSections: List<TvHomeSection>) {
        val oldSections = sections
        val offset = heroOffset
        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldSections.size
            override fun getNewListSize(): Int = newSections.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = oldSections[oldItemPosition]
                val new = newSections[newItemPosition]
                return when {
                    old is TvHomeSection.ChannelSliderRow && new is TvHomeSection.ChannelSliderRow -> true
                    old is TvHomeSection.PosterRow && new is TvHomeSection.PosterRow -> old.title == new.title
                    else -> false
                }
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldSections[oldItemPosition] == newSections[newItemPosition]
        })
        sections = newSections
        diffResult.dispatchUpdatesTo(object : ListUpdateCallback {
            override fun onInserted(position: Int, count: Int) =
                notifyItemRangeInserted(position + offset, count)

            override fun onRemoved(position: Int, count: Int) =
                notifyItemRangeRemoved(position + offset, count)

            override fun onMoved(fromPosition: Int, toPosition: Int) =
                notifyItemMoved(fromPosition + offset, toPosition + offset)

            override fun onChanged(position: Int, count: Int, payload: Any?) =
                notifyItemRangeChanged(position + offset, count, payload)
        })
    }

    fun appendSections(newSections: List<TvHomeSection>) {
        if (newSections.isEmpty()) return
        val start = heroOffset + sections.size
        sections = sections + newSections
        notifyItemRangeInserted(start, newSections.size)
    }

    /** Inserta una fila en la posición [index] (0-based, sin contar el Hero) con notificación
     * dirigida -- a diferencia de [submitSections], no toca ninguna otra fila: sus ViewHolders
     * conservan identidad, posición y foco. Usado por
     * [com.trama.trama.ui.androidtv.catalog.TvCatalogRowsCoordinator] para que una fila fija
     * (p. ej. "Continuar viendo" apareciendo por primera vez) no fuerce un rebind completo de la
     * lista mientras el usuario ya está navegando por ella. */
    fun insertSectionAt(index: Int, section: TvHomeSection) {
        if (index !in 0..sections.size) return
        sections = sections.toMutableList().apply { add(index, section) }
        notifyItemInserted(heroOffset + index)
    }

    /** Quita la fila en [index] (0-based, sin contar el Hero) con notificación dirigida. */
    fun removeSectionAt(index: Int) {
        if (index !in sections.indices) return
        sections = sections.toMutableList().apply { removeAt(index) }
        notifyItemRemoved(heroOffset + index)
    }

    /** Sustituye el contenido de la fila en [index] sin cambiar su posición: mismo ViewHolder,
     * mismo foco si lo tenía -- con [itemAnimator] a null (ver coordinadores que usan este
     * adapter) esto rebinde en sitio en vez de animar una destrucción/creación. */
    fun updateSectionAt(index: Int, section: TvHomeSection) {
        if (index !in sections.indices) return
        sections = sections.toMutableList().apply { this[index] = section }
        notifyItemChanged(heroOffset + index)
    }

    /** Añade una página más a la fila de canales en vivo sin reconstruir el resto de filas
     * (a diferencia de [submitSections]/[appendSections], que operan sobre filas enteras) y sin
     * pasar por notifyItemChanged: escribe directamente en [boundChannelRowHolder], que ya sabe
     * insertar solo los ítems nuevos ([TvChannelSliderRowViewHolder.appendItems]). */
    fun appendChannelItems(newItems: List<HomeSliderItem>) {
        if (newItems.isEmpty()) return
        val index = sections.indexOfFirst { it is TvHomeSection.ChannelSliderRow }
        if (index < 0) return
        val current = sections[index] as TvHomeSection.ChannelSliderRow
        sections = sections.toMutableList().also {
            it[index] = current.copy(items = current.items + newItems)
        }
        boundChannelRowHolder?.appendItems(newItems)
    }

    /** Sustituye los ítems a partir de [startIndex] (p. ej. una página recién enriquecida que no
     *  está al principio de la fila) sin tocar el resto — ver [updateChannelPrefix] para el caso
     *  de la primera página. */
    fun updateChannelRange(startIndex: Int, updatedItems: List<HomeSliderItem>) {
        if (updatedItems.isEmpty()) return
        val index = sections.indexOfFirst { it is TvHomeSection.ChannelSliderRow }
        if (index < 0) return
        val current = sections[index] as TvHomeSection.ChannelSliderRow
        if (startIndex >= current.items.size) return
        val merged = current.items.toMutableList().also { list ->
            updatedItems.forEachIndexed { i, item ->
                val pos = startIndex + i
                if (pos < list.size) list[pos] = item
            }
        }
        sections = sections.toMutableList().also { it[index] = current.copy(items = merged) }
        boundChannelRowHolder?.updateRange(startIndex, updatedItems)
    }

    fun updateChannelPrefix(newPrefix: List<HomeSliderItem>) {
        if (newPrefix.isEmpty()) return
        val index = sections.indexOfFirst { it is TvHomeSection.ChannelSliderRow }
        if (index < 0) return
        val current = sections[index] as TvHomeSection.ChannelSliderRow
        val merged = if (current.items.size > newPrefix.size) {
            newPrefix + current.items.drop(newPrefix.size)
        } else {
            newPrefix
        }
        sections = sections.toMutableList().also {
            it[index] = current.copy(items = merged)
        }
        boundChannelRowHolder?.updatePrefix(newPrefix)
    }

    fun hasSections(): Boolean = sections.isNotEmpty()

    override fun getItemViewType(position: Int): Int = when {
        hasHero && position == HERO_POSITION -> VIEW_TYPE_HERO
        sections[position - heroOffset] is TvHomeSection.ChannelSliderRow -> VIEW_TYPE_CHANNEL_ROW
        else -> VIEW_TYPE_POSTER_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            VIEW_TYPE_HERO -> TvHeroViewHolder.from(
                parent = parent,
                onPlayClick = onPlayClick,
                onNavigateToMenu = onNavigateToMenu,
                onAdvanceHero = ::advanceHeroFromDpad
            )
            VIEW_TYPE_CHANNEL_ROW -> TvChannelSliderRowViewHolder.from(
                parent,
                onChannelClick,
                onNavigateToTop,
                onNavigateToMenu,
                onLoadMoreChannels
            )
            else -> TvHomeRowViewHolder.from(parent, onNavigateToTop, onNavigateToMenu, cardPool = posterPool)
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is TvHeroViewHolder -> holder.bind(heroItems, heroIndex)
            is TvChannelSliderRowViewHolder -> {
                boundChannelRowHolder = holder
                val section = sections[position - heroOffset] as TvHomeSection.ChannelSliderRow
                holder.bind(section.items)
            }
            is TvHomeRowViewHolder -> {
                val section = sections[position - heroOffset] as TvHomeSection.PosterRow
                holder.bind(section)
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder === boundChannelRowHolder) {
            boundChannelRowHolder = null
        }
    }

    override fun getItemCount(): Int = heroOffset + sections.size

    companion object {
        private const val HERO_POSITION = 0
        private const val VIEW_TYPE_HERO = 0
        private const val VIEW_TYPE_POSTER_ROW = 1
        private const val VIEW_TYPE_CHANNEL_ROW = 2
    }
}

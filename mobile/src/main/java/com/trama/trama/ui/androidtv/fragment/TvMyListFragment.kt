package com.trama.trama.ui.androidtv.fragment

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.databinding.FragmentTvMyListBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.adapter.TvMyListPosterAdapter
import com.trama.trama.ui.androidtv.adapter.TvScheduleRowAdapter
import com.trama.trama.ui.androidtv.navigation.TvEdgeAwareGridLayoutManager
import com.trama.trama.ui.androidtv.options.TvOptionsFocus
import com.trama.trama.ui.androidtv.sports.TvSportsFloatingMenu
import com.trama.trama.ui.androidtv.sports.TvSportsMoreGridAdapter
import com.trama.trama.ui.androidtv.viewholder.TvPosterCardViewHolder
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.androidtv.reminders.TvReminderPresenter
import com.trama.trama.ui.content.mylist.MyListActions
import com.trama.trama.ui.content.mylist.MyListRow
import com.trama.trama.ui.content.mylist.MyListRowFormatter
import com.trama.trama.ui.content.model.ProgramItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.navigation.BackNavigationConsumer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Mi lista en Android TV. Mismas cinco secciones y mismos datos que
 * [com.trama.trama.ui.fragments.MyListFragment] (móvil, vía
 * [com.trama.trama.data.repository.MyListRepository]), con la estructura de Opciones TV: columna
 * de secciones a la izquierda y el contenido de la sección a la derecha (en móvil es un
 * desplegable encima de la lista).
 *
 * Navegación: ↑/↓ recorre las secciones SIN cambiar el contenido; OK muestra la sección enfocada y
 * el foco se QUEDA en la columna de secciones; → entra en el contenido que se está mostrando; ← o
 * ATRÁS desde el contenido vuelve a la sección; ← desde una sección abre el menú principal.
 */
class TvMyListFragment :
    BaseFragment<FragmentTvMyListBinding>(FragmentTvMyListBinding::inflate),
    BackNavigationConsumer {

    /** Orden: lo más urgente primero (recordatorios), deportes en su sección propia al final. */
    private enum class Section(@StringRes val titleRes: Int, @StringRes val emptyRes: Int) {
        REMINDERS(R.string.my_list_reminders, R.string.my_list_empty_reminders),
        TV_PROGRAMS(R.string.my_list_tv_programs, R.string.my_list_empty_programs),
        MOVIES(R.string.my_list_movies, R.string.my_list_empty_movies),
        SERIES(R.string.my_list_series, R.string.my_list_empty_series),
        SPORTS(R.string.my_list_sports_events, R.string.my_list_empty_sports)
    }

    /** Contenido ya cargado de una sección, listo para pintar. */
    private sealed class Content {
        data class Rows(val rows: List<MyListRow>, val items: List<ProgramItem>) : Content()
        data class Posters(val items: List<HomePosterItem>) : Content()
        data class Events(val items: List<SportsEvent>) : Content()
    }

    private val sectionViews = linkedMapOf<Section, TextView>()
    private var currentSection = Section.REMINDERS
    private var loadJob: Job? = null

    /** Filas de Recordatorios/Programas a la vista, por clave: de aquí salen las acciones de OK. */
    private var shownRows: Map<String, MyListRow> = emptyMap()

    /**
     * Al cambiar de sección, la lista debe empezar por arriba. Programas y Recordatorios comparten
     * adapter (igual que Películas y Series), así que el RecyclerView conservaba el desplazamiento
     * de la sección anterior y la nueva aparecía "a medias". Solo al CAMBIAR de sección: las recargas
     * de la misma (se quita un elemento, se vuelve de una ficha) no deben mover la lista.
     */
    private var scrollToTopOnNextShow = false

    private lateinit var layoutManager: TvEdgeAwareGridLayoutManager
    private lateinit var rowsAdapter: TvScheduleRowAdapter
    private lateinit var postersAdapter: TvMyListPosterAdapter
    private lateinit var eventsAdapter: TvSportsMoreGridAdapter
    private var shownEvents: List<SportsEvent>? = null

    /** Ancho de celda de la rejilla actual; `null` = lista de una columna. Ver [applySpanCount]. */
    private var wantedCellWidthPx: Int? = null

    override fun initComponents() {
        val container = requireAppContainer()
        rowsAdapter = TvScheduleRowAdapter(onClick = ::showRowActions)
        postersAdapter = TvMyListPosterAdapter()
        eventsAdapter = TvSportsMoreGridAdapter(
            reminderManager = container.reminderManager,
            scope = viewLifecycleOwner.lifecycleScope,
            fillCellWidth = true,
            extraBottomInsetPx = resources.getDimensionPixelSize(R.dimen.tv_my_list_sports_card_extra_bottom_inset)
        )
        layoutManager = TvEdgeAwareGridLayoutManager(
            context = requireContext(),
            onExitLeft = ::focusCurrentSection
        )
        binding.rvMyList.layoutManager = layoutManager
        binding.rvMyList.itemAnimator = null
    }

    override fun initUi() {
        buildSectionRail()
        applySectionChrome()
        binding.tvMyListSectionRail.post { sectionViews[currentSection]?.requestFocus() }
    }

    override fun initListeners() {
        val container = requireAppContainer()
        viewLifecycleOwner.lifecycleScope.launch {
            // Cada vez que la pantalla vuelve a primer plano (p. ej. tras quitar una película
            // desde su ficha) se recarga, y mientras está visible sigue los cambios en vivo.
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                loadCurrentSection(focusContent = false)
                // Los estados cambian con la hora ("avisará a las..." -> "en emisión" -> fuera de la
                // lista): se repasa cada minuto mientras se ve. Sin cambios, los adapters no repintan.
                launch {
                    while (true) {
                        delay(STATUS_REFRESH_MS)
                        loadCurrentSection(focusContent = false)
                    }
                }
                merge(container.myListRepository.changes(), container.watchHistoryRepository.changes())
                    .collect { loadCurrentSection(focusContent = false) }
            }
        }
    }

    // ---- Columna de secciones ----

    private fun buildSectionRail() {
        val rail = binding.tvMyListSectionRail
        rail.removeAllViews()
        sectionViews.clear()
        val inflater = LayoutInflater.from(requireContext())
        Section.entries.forEach { section ->
            val item = inflater.inflate(R.layout.item_tv_options_section, rail, false) as TextView
            item.id = View.generateViewId()
            item.text = getString(section.titleRes)
            // Petición del usuario (2026-09-18, tercera vuelta): las secciones NO cambian solas al
            // pasar el cursor; se cambia con OK... pero OK NUNCA mete el foco en el contenido. La
            // versión anterior sí lo metía, y un segundo OK (muy fácil de dar) activaba el primer
            // elemento sin querer: abrir una película, quitar un recordatorio. Al contenido se entra
            // solo con →, que además nunca cambia de sección: va a lo que se está mostrando.
            // Sin onClickListener, igual que Opciones TV: todo por onKey, consumiendo down Y up
            // (si no, el up de OK dispara performClick()).
            item.setOnKeyListener { _, keyCode, event ->
                val handled = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                if (!handled) return@setOnKeyListener false
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener true
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> (activity as? TvMainActivity)?.focusRailMenu()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> enterShownContent()
                    // OK mantenido: sin repetición, para no recargar la sección en bucle.
                    else -> if (event.repeatCount == 0 && section != currentSection) {
                        selectSection(section, focusContent = false)
                    }
                }
                true
            }
            rail.addView(item)
            sectionViews[section] = item
        }
        TvOptionsFocus.wireVerticalList(sectionViews.values.toList())
    }

    /** → desde la columna de secciones: foco al contenido de la sección que se está MOSTRANDO
     *  (aunque el cursor esté sobre otra sin confirmar con OK). */
    private fun enterShownContent() {
        if (loadJob?.isActive == true) {
            loadCurrentSection(focusContent = true)
        } else {
            focusContentItem(0)
        }
    }

    private fun selectSection(section: Section, focusContent: Boolean) {
        // Sección nueva = su contenido se abre SIEMPRE por la primera fila (ver showContent).
        scrollToTopOnNextShow = true
        currentSection = section
        applySectionChrome()
        loadCurrentSection(focusContent)
    }

    private fun applySectionChrome() {
        sectionViews.forEach { (section, view) -> view.isSelected = section == currentSection }
        binding.tvMyListContentTitle.setText(currentSection.titleRes)
    }

    private fun focusCurrentSection() {
        sectionViews[currentSection]?.requestFocus()
    }

    // ---- Contenido ----

    private fun loadCurrentSection(focusContent: Boolean) {
        val section = currentSection
        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val content = runCatching { loadContent(section) }.getOrNull() ?: return@launch
            if (bindingOrNull == null || section != currentSection) return@launch
            showContent(section, content, focusContent)
        }
    }

    private suspend fun loadContent(section: Section): Content {
        val container = requireAppContainer()
        val repository = container.myListRepository
        return when (section) {
            Section.REMINDERS, Section.TV_PROGRAMS -> {
                val now = System.currentTimeMillis()
                val rows = if (section == Section.REMINDERS) {
                    container.myListRowsBuilder.reminders(now)
                } else {
                    container.myListRowsBuilder.programs(now)
                }
                val context = requireContext()
                Content.Rows(rows, rows.map { MyListRowFormatter.toScheduleItem(context, it, now) })
            }
            Section.MOVIES, Section.SERIES -> {
                val kind = if (section == Section.MOVIES) CatalogKind.MOVIES else CatalogKind.SERIES
                val items = container.watchHistoryRepository.mergePlaybackProgress(repository.getCatalogItems(kind))
                Content.Posters(items.map(HomePosterMapper::fromCatalogItem))
            }
            Section.SPORTS -> Content.Events(repository.getSportsEvents())
        }
    }

    private fun showContent(section: Section, content: Content, focusContent: Boolean) {
        val recyclerView = binding.rvMyList
        val hadFocus = recyclerView.hasFocus()
        val focusedPosition = recyclerView.focusedChild
            ?.let(recyclerView::getChildAdapterPosition)
            ?.takeIf { it != RecyclerView.NO_POSITION } ?: 0

        val count = when (content) {
            is Content.Rows -> {
                shownRows = content.rows.associateBy { it.key }
                useAdapter(rowsAdapter, cellWidthPx = null)
                rowsAdapter.submitItems(content.items)
                content.items.size
            }
            is Content.Posters -> {
                useAdapter(postersAdapter, TvPosterCardViewHolder.gridCellWidthPx(requireContext()))
                postersAdapter.submitItems(content.items)
                content.items.size
            }
            is Content.Events -> {
                useAdapter(eventsAdapter, sportsCellWidthPx())
                // Este adapter repinta entero (notifyDataSetChanged): solo si de verdad cambió.
                if (content.items != shownEvents) {
                    shownEvents = content.items
                    eventsAdapter.submitEvents(content.items)
                }
                content.items.size
            }
        }

        if (scrollToTopOnNextShow) {
            scrollToTopOnNextShow = false
            recyclerView.scrollToPosition(0)
        }

        val isEmpty = count == 0
        binding.tvMyListEmpty.setText(section.emptyRes)
        binding.tvMyListEmpty.isVisible = isEmpty
        recyclerView.isVisible = !isEmpty

        when {
            isEmpty -> if (hadFocus) focusCurrentSection()
            focusContent -> focusContentItem(0)
            // El elemento enfocado desapareció (o el adapter repintó entero) y el foco se perdió:
            // al vecino más cercano, nunca "en el aire".
            hadFocus -> recyclerView.post {
                val rv = bindingOrNull?.rvMyList ?: return@post
                if (!rv.hasFocus()) focusContentItem(focusedPosition.coerceAtMost(count - 1))
            }
        }
    }

    /** Cambia de adapter solo si hace falta (cambio de sección a otro tipo de contenido) y ajusta
     * las columnas: `null` = lista de una columna; si no, las que quepan en el ancho del panel. */
    private fun useAdapter(adapter: RecyclerView.Adapter<*>, cellWidthPx: Int?) {
        val recyclerView = binding.rvMyList
        if (recyclerView.adapter !== adapter) recyclerView.adapter = adapter
        wantedCellWidthPx = cellWidthPx
        if (applySpanCount()) return
        // Aún sin medir (primera carga): esperar al layout, pero aplicar DESPUÉS de él (post).
        // Cambiar `spanCount` DENTRO del pase de layout pide otro layout que Android descarta, y
        // la rejilla se quedaba con la columna única de la sección anterior (recordatorios o
        // eventos) en vez de volver a sus columnas.
        recyclerView.doOnLayout { it.post { if (bindingOrNull != null) applySpanCount() } }
    }

    /** Aplica las columnas de [wantedCellWidthPx] (el valor VIGENTE, no el de cuando se pidió: una
     * aplicación diferida no debe pisar la de una sección elegida después). `false` si la lista
     * todavía no tiene ancho. */
    private fun applySpanCount(): Boolean {
        val recyclerView = binding.rvMyList
        val cellWidthPx = wantedCellWidthPx
        if (cellWidthPx == null) {
            layoutManager.spanCount = 1
            return true
        }
        val available = recyclerView.width - recyclerView.paddingStart - recyclerView.paddingEnd
        if (available <= 0) return false
        layoutManager.spanCount = (available / cellWidthPx).coerceAtLeast(1)
        return true
    }

    /** Ancho de celda de las tarjetas de eventos EN MI LISTA (más anchas que las de Deportes; la
     *  tarjeta rellena la celda). Si caben dos así, hay dos columnas; si no, una a todo el ancho. */
    private fun sportsCellWidthPx(): Int =
        resources.getDimensionPixelSize(R.dimen.tv_my_list_sports_card_width) +
            2 * resources.getDimensionPixelSize(R.dimen.tv_sports_event_card_margin)

    /** Enfoca el elemento [position] del contenido; reintenta unos frames porque justo tras un
     * `submit` su ViewHolder puede no existir todavía. */
    private fun focusContentItem(position: Int, attempt: Int = 0) {
        val recyclerView = bindingOrNull?.rvMyList ?: return
        val count = recyclerView.adapter?.itemCount ?: 0
        if (count == 0 || !recyclerView.isVisible) return
        val target = position.coerceIn(0, count - 1)
        if (attempt == 0) recyclerView.scrollToPosition(target)
        val itemView = recyclerView.findViewHolderForAdapterPosition(target)?.itemView
        if (itemView != null && itemView.requestFocus()) return
        if (attempt < FOCUS_ATTEMPTS) recyclerView.post { focusContentItem(position, attempt + 1) }
    }

    // ---- Acciones ----

    /**
     * OK sobre un recordatorio o programa: sus acciones según el estado (en móvil son botones de la
     * fila desplegada). Ver canal (en emisión), Ver desde el principio (catch-up), Cancelar posponer,
     * Activar recordatorio (programa que aún no empieza) y, siempre, Quitar.
     */
    private fun showRowActions(item: ProgramItem, anchor: View) {
        val key = item.sourceKey ?: return
        val row = shownRows[key]
        val isReminder = row?.isReminder ?: (currentSection == Section.REMINDERS)
        val activity = requireActivity()
        val scope = viewLifecycleOwner.lifecycleScope
        val options = buildList {
            if (row != null && row.canWatchLive) {
                add(TvSportsFloatingMenu.Option(R.drawable.ic_play_circle, getString(R.string.my_list_action_watch)) {
                    MyListActions.watchLive(activity, row)
                })
            }
            if (row != null && row.canWatchCatchup()) {
                add(TvSportsFloatingMenu.Option(R.drawable.ic_restart_circle, getString(R.string.my_list_action_watch_catchup)) {
                    scope.launch { MyListActions.watchFromStart(activity, row) }
                })
            }
            if (row != null && row.canCancelSnooze) {
                add(TvSportsFloatingMenu.Option(R.drawable.ic_alarm, getString(R.string.my_list_action_cancel_snooze)) {
                    scope.launch {
                        if (TvReminderPresenter.cancelSnooze(activity, key)) {
                            Toast.makeText(activity.applicationContext, R.string.my_list_snooze_cancelled, Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
            if (row != null && row.canSetReminder) {
                add(TvSportsFloatingMenu.Option(R.drawable.ic_alarm, getString(R.string.my_list_action_set_reminder)) {
                    scope.launch { MyListActions.setReminder(activity, row) }
                })
            }
            add(
                TvSportsFloatingMenu.Option(
                    iconRes = if (isReminder) R.drawable.ic_alarm_fill else R.drawable.ic_minus_fill,
                    label = getString(
                        if (isReminder) R.string.my_list_remove_reminder else R.string.my_list_remove_item
                    ),
                    action = { removeRow(key, isReminder) }
                )
            )
        }
        TvSportsFloatingMenu.show(anchor, options)
    }

    private fun removeRow(key: String, isReminder: Boolean) {
        val appContext = requireContext().applicationContext
        val repository = requireAppContainer().myListRepository
        viewLifecycleOwner.lifecycleScope.launch {
            val removed = runCatching {
                if (isReminder) repository.removeReminderByKey(key) else repository.removeTvProgramByKey(key)
            }.getOrDefault(false)
            if (removed) {
                val messageRes = if (isReminder) R.string.tv_reminder_removed else R.string.my_list_item_removed
                Toast.makeText(appContext, messageRes, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- ATRÁS ----

    /** ATRÁS desde el contenido vuelve a su sección; desde una sección, lo normal (menú principal). */
    override fun canHandleBack(): Boolean = bindingOrNull?.rvMyList?.hasFocus() == true

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        focusCurrentSection()
        return true
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        bindingOrNull?.rvMyList?.adapter = null
        sectionViews.clear()
        shownEvents = null
        super.onDestroyView()
    }

    private companion object {
        const val STATUS_REFRESH_MS = 60_000L
        const val FOCUS_ATTEMPTS = 8
    }
}

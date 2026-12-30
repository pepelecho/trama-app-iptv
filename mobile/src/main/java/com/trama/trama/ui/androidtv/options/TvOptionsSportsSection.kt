package com.trama.trama.ui.androidtv.options

import com.trama.trama.data.sports.SportsNames
import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.SportsAutocompleteCatalog
import com.trama.trama.ui.fragments.settings.SportsAutocompleteItem
import com.trama.trama.ui.fragments.settings.SportsSettingsUiState
import com.trama.trama.ui.fragments.settings.SportsSettingsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Contenido TV de la sección **Deportes**. Panel de navegación: la pantalla principal lista los
 * apartados y cada uno abre una subpantalla propia (mismo contenedor de filas, back-stack interno).
 *
 * Toda la lógica/persistencia es la del móvil — comparte [SportsSettingsViewModel]; aquí solo cambia
 * la presentación e interacción para mando:
 *  - Notificaciones (toggle en línea)
 *  - Canales deportivos (categoría → canales)
 *  - Prioridad de deportes (subir/bajar/quitar + añadir con autocompletado)
 *  - Eventos destacados (lista de reglas + editor de regla + selección de deportes), con
 *    autocompletado de deportes / torneos / equipos reutilizando `SportsAutocompleteCatalog`.
 */
class TvOptionsSportsSection(
    private val host: Fragment,
    private val onRowsChanged: (TvOptionsFocus.FocusMemo?, TvOptionsFocus.FocusPolicy) -> Unit = { _, _ -> },
    private val onTitleChange: (title: String, showBack: Boolean) -> Unit = { _, _ -> }
) {

    private val viewModel: SportsSettingsViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.sportsSettingsViewModelFactory())[SportsSettingsViewModel::class.java]
    }

    private sealed interface Screen {
        data object Main : Screen
        data object Channels : Screen
        data class ChannelDetail(val categoryKey: String) : Screen
        data object Priority : Screen
        data object Featured : Screen
        data object FeaturedEditor : Screen
        data object FeaturedSportsSelect : Screen
    }

    private var rows: LinearLayout? = null
    private var observing = false
    private var state: SportsSettingsUiState = SportsSettingsUiState()
    private var screen: Screen = Screen.Main
    private val backStack = ArrayDeque<Screen>()
    /** Tag de la fila enfocada al abandonar cada nivel, para restaurar el foco al volver. */
    private val returnTags = ArrayDeque<String?>()

    private var channelSaveJob: Job? = null

    /** Carga progresiva guiada por el selector: nº de filas actualmente pintadas de la lista de
     *  categorías y de la lista de canales de una categoría. Se amplían en páginas cuando el foco
     *  se acerca al final (ver [WindowedList]). Se conservan entre re-renders reactivos; se
     *  reinician a [PAGE_SIZE] al navegar. Evita inflar cientos de filas de golpe (bloqueo / ANR). */
    private var categoriesWindow = PAGE_SIZE
    private var channelsWindow = PAGE_SIZE
    /** Lista con ventana activa ahora mismo. Un `render()` la invalida (pone a null) para que un
     *  `post` de "añadir página" en vuelo de la lista anterior no pinte filas sobre la nueva. */
    private var activeWindowedList: WindowedList? = null

    /** El usuario acaba de navegar (goTo/onBack): el foco debe aterrizar en el contenido aunque
     *  la pantalla llegue vacía por carga async. Se limpia cuando el foco ya está dentro. */
    private var pendingEnterFocus = false

    /** Tag de la fila enfocada justo antes de abrir un diálogo de acciones (borrar / reordenar):
     *  el re-render que dispara la mutación restaura el foco ahí en vez de dejarlo caer al rail. */
    private var refocusAfterMutation: String? = null

    /** Un emit del ViewModel pidió reconstruir la pantalla mientras había un campo de texto en
     *  edición: se aplaza hasta que el usuario sale del campo (si no, `removeAllViews()` destruye
     *  el EditText enfocado y deja el foco/estado colgado — típico en la primera carga). */
    private var deferredRender = false

    // --- Prioridad: campo "Añadir deporte" con autocompletado ---
    private var priorityAddDraft: String = ""
    private var priorityAddField: TvOptionsAutocompleteField? = null

    // --- Eventos destacados: borrador del editor de regla ---
    private var featuredEditingRuleId: String? = null
    private val featuredSelectedSports = linkedSetOf<String>()
    private var featuredTournament: String = ""
    private var featuredEvent: String = ""
    private var featuredExcludeYouth: Boolean = false
    private var featuredExcludeFemale: Boolean = false

    private var tournamentField: TvOptionsAutocompleteField? = null
    private var teamField: TvOptionsAutocompleteField? = null

    // Catálogos de autocompletado (equipos/ligas se cargan bajo demanda, como en móvil).
    private var teamItems: List<SportsAutocompleteItem> = emptyList()
    private var leagueItems: List<SportsAutocompleteItem> = emptyList()
    private var teamsCatalogLoaded = false

    fun bind(target: LinearLayout) {
        rows = target
        screen = Screen.Main
        backStack.clear()
        returnTags.clear()
        categoriesWindow = PAGE_SIZE
        channelsWindow = PAGE_SIZE
        // Entrada explícita a Deportes desde el rail: el foco debe aterrizar en el contenido en
        // cuanto haya filas (aunque la 1ª pintada sea el "Cargando…").
        pendingEnterFocus = true
        ensureObserving()
        render(target, viewModel.uiState.value.also { state = it })
    }

    /**
     * La sección deja de estar a la vista (el usuario abrió otra). TODAS las secciones pintan en el
     * mismo contenedor de filas de [TvOptionsFragment]: sin soltarlo aquí, un cambio reactivo
     * posterior (config, listas, estado de deportes...) repintaba ESTA sección encima de la que el
     * usuario estaba viendo -- "estoy en General y de repente aparece Otros". [bind] lo vuelve a
     * tomar al regresar. No cancela trabajos pendientes (p. ej. un guardado en curso).
     */
    fun detach() {
        rows = null
    }

    fun onDestroyView() {
        rows = null
        channelSaveJob = null
        activeWindowedList = null
        priorityAddField = null
        tournamentField = null
        teamField = null
    }

    /** BACK del host. `true` si consumió. */
    fun onBack(): Boolean {
        // 1) Desplegable de sugerencias abierto → cerrarlo y volver el foco al campo (una pulsación).
        val withSuggestions = activeAutocompleteFields().filter { it.hasSuggestions() }
        if (withSuggestions.isNotEmpty()) {
            withSuggestions.firstOrNull()?.focusField()
            withSuggestions.forEach { it.clearSuggestions() }
            return true
        }
        // 2) Retroceder un nivel del back-stack interno.
        val previous = backStack.removeLastOrNull() ?: return false
        val returnTag = returnTags.removeLastOrNull()
        screen = previous
        pendingEnterFocus = true
        rows?.let { render(it, state, focusOverride = returnTag) }
        return true
    }

    private fun activeAutocompleteFields(): List<TvOptionsAutocompleteField> =
        listOfNotNull(priorityAddField, tournamentField, teamField)

    /**
     * Re-cablear tras (re)pintar sugerencias. Respeta DÓNDE está el foco realmente: si el usuario
     * ya bajó a una fila de sugerencia, se conserva esa fila; sólo si el foco está en el propio
     * campo (o se ha perdido) se apunta al campo que abrió el desplegable.
     */
    private fun rebindAfterSuggestions() {
        val rows = rows ?: return
        // Se acaba de salir de un campo de texto: si había un re-render aplazado, hazlo ahora
        // (pantalla completa) en vez del re-cableado ligero.
        if (deferredRender && !isEditingText(rows)) {
            deferredRender = false
            render(rows, state)
            return
        }
        val captured = TvOptionsFocus.captureFocus(rows)
        val memo = captured ?: run {
            val field = activeAutocompleteFields().firstOrNull { it.hasSuggestions() }
            (field?.fieldRow?.tag as? String)?.let { TvOptionsFocus.FocusMemo(it, -1) }
        }
        onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
    }

    /** ¿Hay un EditText en modo edición (cursor visible) dentro del contenedor? */
    private fun isEditingText(container: View): Boolean {
        val focused = container.findFocus()
        return focused is EditText && focused.isCursorVisible
    }

    /**
     * Reconstruye la pantalla salvo que haya un campo de texto en edición: en ese caso se aplaza
     * (ver [deferredRender]) hasta que el usuario salga del campo. Evita que `removeAllViews()`
     * destruya el EditText enfocado a media escritura (foco/estado colgado en la primera carga).
     */
    private fun requestRender() {
        val rows = rows ?: return
        if (isEditingText(rows)) {
            deferredRender = true
            return
        }
        deferredRender = false
        render(rows, state)
    }

    private fun goTo(target: Screen) {
        backStack.addLast(screen)
        returnTags.addLast(currentFocusTag())
        screen = target
        pendingEnterFocus = true
        when (target) {
            Screen.Channels -> categoriesWindow = PAGE_SIZE
            is Screen.ChannelDetail -> channelsWindow = PAGE_SIZE
            else -> Unit
        }
        rows?.let { render(it, state, focusFirst = true) }
    }

    private fun currentFocusTag(): String? =
        (host.activity?.currentFocus?.tag as? String)?.takeIf { it.startsWith(TAG_PREFIX) }

    private fun ensureObserving() {
        if (observing) return
        observing = true
        host.viewLifecycleOwner.lifecycleScope.launch {
            host.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { newState ->
                    // Cada pantalla SOLO se reconstruye si cambian los datos que ELLA muestra. Un
                    // emit del ViewModel por otra cosa (catálogo, equipos/ligas, config…) no debe
                    // hacer `removeAllViews()` a media navegación: dejaba un frame sin nada enfocado
                    // y el foco se escapaba al rail de secciones ("se bloquea y se va al menú").
                    val prev = state
                    state = newState
                    when (screen) {
                        Screen.FeaturedEditor ->
                            // Solo re-empujar catálogos si cambió el catálogo de deportes; los de
                            // equipos/ligas los empuja `ensureTeamsCatalog`. Un emit por cualquier
                            // otra cosa NO debe tocar los campos (robaría el foco mientras navegas).
                            if (newState.catalogItems != prev.catalogItems) pushFeaturedCatalogs()
                        Screen.Priority ->
                            if (newState.sportPriorities != prev.sportPriorities) {
                                requestRender()
                            } else if (newState.catalogItems != prev.catalogItems) {
                                priorityAddField?.setCatalog(
                                    SportsAutocompleteCatalog.fromSports(newState.catalogItems),
                                    autocompleteEnabled = true
                                )
                            }
                        Screen.Channels, is Screen.ChannelDetail ->
                            if (newState.channelCategories != prev.channelCategories ||
                                newState.channelsLoading != prev.channelsLoading
                            ) requestRender()
                        Screen.Featured ->
                            if (newState.featuredRules != prev.featuredRules) requestRender()
                        Screen.FeaturedSportsSelect ->
                            if (newState.filterSports != prev.filterSports) requestRender()
                        Screen.Main ->
                            if (mainNeedsRerender(prev, newState)) requestRender()
                    }
                }
            }
        }
    }

    /** La pantalla principal de Deportes solo muestra: aviso de notificaciones + resúmenes
     *  (nº canales / prioridades / reglas). Solo se reconstruye si cambia algo de eso. */
    private fun mainNeedsRerender(old: SportsSettingsUiState, new: SportsSettingsUiState): Boolean =
        old.isLoading != new.isLoading ||
            old.featuredAutoRemindersEnabled != new.featuredAutoRemindersEnabled ||
            old.sportPriorities != new.sportPriorities ||
            old.featuredRules.size != new.featuredRules.size ||
            old.channelSelection != new.channelSelection

    // ------------------------------------------------------------------ render

    private fun render(
        rows: LinearLayout,
        state: SportsSettingsUiState,
        focusOverride: String? = null,
        focusFirst: Boolean = false
    ) {
        val ctx = host.requireContext()
        deferredRender = false
        activeWindowedList = null
        // Si una mutación pasó por un diálogo (borrar / reordenar), el foco estaba en el diálogo y
        // `captureFocus` no lo ve: usamos la fila que estaba enfocada ANTES de abrir el diálogo.
        val pendingRefocus = refocusAfterMutation.also { refocusAfterMutation = null }
        val captured = TvOptionsFocus.captureFocus(rows)
            ?: pendingRefocus?.let { TvOptionsFocus.FocusMemo(it, -1) }
        rows.removeAllViews()
        tournamentField = null
        teamField = null
        priorityAddField = null

        onTitleChange(
            when (screen) {
                Screen.Channels, is Screen.ChannelDetail -> ctx.getString(R.string.sports_settings_channels_title)
                Screen.Priority -> ctx.getString(R.string.sports_settings_priority_title)
                Screen.Featured, Screen.FeaturedEditor -> ctx.getString(R.string.tv_sports_featured_title)
                Screen.FeaturedSportsSelect -> ctx.getString(R.string.tv_sports_featured_sports_select_title)
                Screen.Main -> ctx.getString(R.string.settings_section_sports)
            },
            screen != Screen.Main
        )

        // La principal de Deportes NO muestra pantalla de carga: sus filas (toggle + accesos) se
        // pintan siempre y las cifras se rellenan al llegar los datos (re-render REFRESH que
        // conserva el foco). Así el foco entra directo al contenido y nunca salta al rail.
        if (captured != null) pendingEnterFocus = false

        when (val s = screen) {
            Screen.Main -> renderMain(rows, ctx, state)
            Screen.Channels -> renderChannels(rows, ctx, state)
            is Screen.ChannelDetail -> renderChannelDetail(rows, ctx, state, s.categoryKey)
            Screen.Priority -> renderPriority(rows, ctx, state)
            Screen.Featured -> renderFeatured(rows, ctx, state)
            Screen.FeaturedEditor -> renderFeaturedEditor(rows, ctx, state)
            Screen.FeaturedSportsSelect -> renderFeaturedSportsSelect(rows, ctx, state)
        }

        val memo = when {
            focusOverride != null -> TvOptionsFocus.FocusMemo(focusOverride, -1)
            focusFirst || pendingEnterFocus -> null
            else -> captured
        }
        val policy = if (focusFirst || focusOverride != null || pendingEnterFocus) {
            TvOptionsFocus.FocusPolicy.ENTER
        } else {
            TvOptionsFocus.FocusPolicy.REFRESH
        }
        onRowsChanged(memo, policy)
        // Si el foco ya aterrizó en el contenido, la "entrada pendiente" está saldada: los
        // siguientes re-renders reactivos son REFRESH (conservan la fila, no fuerzan ENTER).
        if (pendingEnterFocus && rows.findFocus() != null) pendingEnterFocus = false
    }

    private fun renderMain(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        val remindersToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.sports_settings_notifications_title),
            subtitle = ctx.getString(R.string.sports_settings_notifications_description),
            initiallyOn = state.featuredAutoRemindersEnabled,
            onToggle = { enabled ->
                host.viewLifecycleOwner.lifecycleScope.launch {
                    viewModel.setFeaturedAutoRemindersEnabled(enabled)
                }
            }
        )
        remindersToggle.view.tag = "${TAG_PREFIX}main:notifications"
        rows.addView(remindersToggle.view)

        rows.addView(
            navRow(
                rows,
                tag = "${TAG_PREFIX}main:channels",
                title = ctx.getString(R.string.sports_settings_channels_title),
                subtitle = ctx.getString(R.string.tv_options_sports_channels_subtitle),
                trailing = channelsSummary(ctx, state),
                onOpen = { goTo(Screen.Channels) }
            )
        )
        rows.addView(
            navRow(
                rows,
                tag = "${TAG_PREFIX}main:priority",
                title = ctx.getString(R.string.sports_settings_priority_title),
                subtitle = ctx.getString(R.string.tv_options_sports_priority_subtitle),
                trailing = state.sportPriorities.take(3).joinToString(", ") { SportsNames.sport(it) }.ifBlank { "—" },
                onOpen = { goTo(Screen.Priority) }
            )
        )
        rows.addView(
            navRow(
                rows,
                tag = "${TAG_PREFIX}main:featured",
                title = ctx.getString(R.string.sports_settings_featured_title),
                subtitle = ctx.getString(R.string.tv_options_sports_featured_subtitle),
                trailing = ctx.resources.getQuantityString(
                    R.plurals.tv_options_sports_featured_summary, state.featuredRules.size, state.featuredRules.size
                ),
                onOpen = { goTo(Screen.Featured) }
            )
        )
    }

    // ------------------------------------------------------------------ channels

    private fun renderChannels(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        rows.addView(hint(ctx.getString(R.string.tv_options_sports_channels_pick_hint)))

        if (state.channelCategories.isEmpty()) {
            rows.addView(
                hint(
                    ctx.getString(
                        if (state.channelsLoading) R.string.tv_options_sports_channels_loading
                        else R.string.sports_settings_channels_empty
                    )
                )
            )
            return
        }

        val categories = state.channelCategories
        WindowedList(
            rows = rows,
            total = categories.size,
            initialShown = categoriesWindow,
            onWindow = { categoriesWindow = it }
        ) { i ->
            val category = categories[i]
            val selectedCount = category.channels.count { state.channelSelection.isChannelSelected(it.key) }
            TvOptionsRows.actionRow(
                parent = rows,
                title = category.name,
                subtitle = category.playlistName.takeIf { it.isNotBlank() },
                trailing = "$selectedCount/${category.channels.size}",
                showChevron = true,
                onActivate = { goTo(Screen.ChannelDetail(category.key)) }
            ).also { it.tag = "${TAG_PREFIX}cat:${category.key}" }
        }.render()
    }

    private fun renderChannelDetail(
        rows: LinearLayout,
        ctx: Context,
        state: SportsSettingsUiState,
        categoryKey: String
    ) {
        val category = state.channelCategories.firstOrNull { it.key == categoryKey }
        if (category == null) {
            rows.addView(
                hint(
                    ctx.getString(
                        if (state.channelsLoading) R.string.tv_options_sports_channels_loading
                        else R.string.sports_settings_channels_empty
                    )
                )
            )
            return
        }
        onTitleChange(category.name, true)

        val toggleAll = TvOptionsRows.switchRow(
            parent = rows,
            title = ctx.getString(R.string.tv_options_sports_channel_select_all),
            checked = state.channelSelection.isCategoryFullySelected(category),
            // OJO: `state` aquí es el PARÁMETRO de renderChannelDetail (foto del momento de pintar) y
            // sombrea la propiedad. La lambda debe leer la propiedad viva: si no, tras "seleccionar
            // todos" seguía viendo la categoría sin seleccionar y volvía a seleccionarla en vez de
            // deseleccionar (solo funcionaba tras salir y volver a entrar). Parental no tiene el parámetro.
            onActivate = {
                val live = this@TvOptionsSportsSection.state
                setAllChannels(category, !live.channelSelection.isCategoryFullySelected(category))
            }
        )
        toggleAll.tag = "${TAG_PREFIX}chan:all"
        rows.addView(toggleAll)

        val channels = category.channels
        WindowedList(
            rows = rows,
            total = channels.size,
            initialShown = channelsWindow,
            onWindow = { channelsWindow = it }
        ) { i -> channelRow(rows, ctx, category, channels[i]) }.render()
    }

    /**
     * Carga progresiva guiada por el selector para listas largas (categorías / canales de una
     * categoría). Pinta sólo [initialShown] filas; cuando el foco baja hasta las últimas
     * [LOAD_MORE_AHEAD] filas visibles, añade la siguiente página ([PAGE_SIZE] filas más). Así
     * nunca se inflan cientos de filas de golpe (bloqueo de la UI / ANR) y no hace falta barra de
     * progreso.
     *
     * El nº de filas mostradas se propaga vía [onWindow] para conservarlo entre re-renders
     * reactivos del observador (la lista no se "encoge" bajo el usuario). Se reinicia a [PAGE_SIZE]
     * al entrar/salir de la subpantalla (goTo / bind).
     */
    private inner class WindowedList(
        private val rows: LinearLayout,
        private val total: Int,
        initialShown: Int,
        private val onWindow: (Int) -> Unit,
        private val rowAt: (Int) -> View
    ) {
        private var shown = if (total <= 0) 0
            else initialShown.coerceIn(minOf(PAGE_SIZE, total), total)
        private var appending = false

        fun render() {
            if (total <= 0) return
            activeWindowedList = this
            onWindow(shown)
            for (i in 0 until shown) attach(i)
        }

        private fun attach(index: Int) {
            val row = rowAt(index)
            rows.addView(row)
            // Las últimas filas de la ventana disparan la carga de la siguiente página al recibir
            // el foco (aún quedan [LOAD_MORE_AHEAD] filas por recorrer → sin salto perceptible).
            if (shown < total && index >= shown - LOAD_MORE_AHEAD) {
                row.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) scheduleNextPage() }
            }
        }

        private fun scheduleNextPage() {
            if (appending || shown >= total) return
            appending = true
            // `post`: no modificar la jerarquía de vistas dentro del propio callback de foco.
            rows.post {
                appending = false
                if (activeWindowedList !== this@WindowedList || rows.parent == null ||
                    shown >= total
                ) return@post
                val from = shown
                shown = (shown + PAGE_SIZE).coerceAtMost(total)
                onWindow(shown)
                for (i in from until shown) attach(i)
                // Re-cablear la navegación D-pad con las filas nuevas; el foco no se mueve
                // (REFRESH + foco ya dentro del contenedor).
                onRowsChanged(TvOptionsFocus.captureFocus(rows), TvOptionsFocus.FocusPolicy.REFRESH)
            }
        }
    }

    private fun channelRow(
        parent: LinearLayout,
        ctx: Context,
        category: com.trama.trama.data.model.sports.SportsChannelCategoryOption,
        channel: com.trama.trama.data.model.sports.SportsChannelOption
    ): View = TvOptionsRows.switchRow(
        parent = parent,
        title = channel.name,
        checked = state.channelSelection.isChannelSelected(channel.key),
        onActivate = {
            setChannel(category, channel.key, !state.channelSelection.isChannelSelected(channel.key))
        }
    ).also { it.tag = "${TAG_PREFIX}chan:${channel.key}" }

    /**
     * Conmuta un canal SIN reconstruir la pantalla (evitaba parpadeo de foco / escape al rail):
     * se actualiza el switch de la fila y el de "Seleccionar todos", y se guarda con debounce.
     */
    private fun setChannel(
        category: com.trama.trama.data.model.sports.SportsChannelCategoryOption,
        channelKey: String,
        checked: Boolean
    ) {
        val newSelection = state.channelSelection.withChannelSelection(channelKey, checked)
        state = state.copy(channelSelection = newSelection)
        val rows = rows ?: return
        findByTag(rows, "${TAG_PREFIX}chan:$channelKey")?.let { TvOptionsRows.setRowChecked(it, checked) }
        findByTag(rows, "${TAG_PREFIX}chan:all")
            ?.let { TvOptionsRows.setRowChecked(it, newSelection.isCategoryFullySelected(category)) }
        scheduleChannelSave(newSelection)
    }

    private fun setAllChannels(
        category: com.trama.trama.data.model.sports.SportsChannelCategoryOption,
        checked: Boolean
    ) {
        val newSelection = state.channelSelection.withCategorySelection(category, checked)
        state = state.copy(channelSelection = newSelection)
        val rows = rows ?: return
        findByTag(rows, "${TAG_PREFIX}chan:all")?.let { TvOptionsRows.setRowChecked(it, checked) }
        category.channels.forEach { ch ->
            findByTag(rows, "${TAG_PREFIX}chan:${ch.key}")
                ?.let { TvOptionsRows.setRowChecked(it, newSelection.isChannelSelected(ch.key)) }
        }
        scheduleChannelSave(newSelection)
    }

    private fun scheduleChannelSave(newSelection: SportsChannelSelection) {
        channelSaveJob?.cancel()
        channelSaveJob = host.viewLifecycleOwner.lifecycleScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            viewModel.saveChannelSelection(newSelection)
            channelSaveJob = null
        }
    }

    // ------------------------------------------------------------------ priority

    private fun renderPriority(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        rows.addView(hint(ctx.getString(R.string.tv_options_sports_priority_tv_hint)))

        val field = TvOptionsAutocompleteField(
            parent = rows,
            label = ctx.getString(R.string.sports_settings_add_sport),
            initialValue = priorityAddDraft,
            hint = ctx.getString(R.string.sports_settings_add_sport_hint),
            fieldTag = "${TAG_PREFIX}prio:addfield",
            onTextChanged = { priorityAddDraft = it },
            onSuggestionsChanged = { rebindAfterSuggestions() }
        )
        field.onPicked = { item ->
            field.setText(item.displayName)
            priorityAddDraft = item.displayName
        }
        priorityAddField = field
        rows.addView(field.fieldRow)
        // Autocompletado siempre activo en Opciones TV (el kill-switch remoto no debe apagarlo aquí).
        field.setCatalog(SportsAutocompleteCatalog.fromSports(state.catalogItems), autocompleteEnabled = true)

        val addBtn = TvOptionsRows.primaryAction(
            parent = rows,
            label = ctx.getString(R.string.sports_settings_add_sport),
            onActivate = {
                val entries = priorityAddField?.currentText().orEmpty()
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (entries.isEmpty()) {
                    toast(R.string.sports_settings_no_valid_sport); return@primaryAction
                }
                host.viewLifecycleOwner.lifecycleScope.launch {
                    if (viewModel.addSportPriorities(entries)) {
                        priorityAddDraft = ""
                        priorityAddField?.setText("")
                    } else {
                        toast(R.string.sports_settings_no_valid_sport)
                    }
                }
            }
        )
        addBtn.tag = "${TAG_PREFIX}prio:addbtn"
        rows.addView(addBtn)

        if (state.sportPriorities.isEmpty()) {
            rows.addView(hint(ctx.getString(R.string.sports_settings_no_valid_sport)))
        }
        state.sportPriorities.forEachIndexed { index, sport ->
            val row = TvOptionsRows.actionRow(
                parent = rows,
                title = "%02d · %s".format(index + 1, SportsNames.sport(sport)),
                showChevron = true,
                onActivate = { showPriorityActions(ctx, sport, index, state.sportPriorities) }
            )
            row.tag = "${TAG_PREFIX}prio:$sport"
            rows.addView(row)
        }
    }

    private fun showPriorityActions(ctx: Context, sport: String, index: Int, priorities: List<String>) {
        refocusAfterMutation = "${TAG_PREFIX}prio:$sport"
        val actions = buildList {
            if (index > 0) add(Action.UP to "↑ ${ctx.getString(R.string.tv_options_sports_priority_move_up)}")
            if (index < priorities.lastIndex) {
                add(Action.DOWN to "↓ ${ctx.getString(R.string.tv_options_sports_priority_move_down)}")
            }
            add(Action.REMOVE to "✕ ${ctx.getString(R.string.tv_options_sports_priority_remove)}")
        }
        TvSettingsChoiceDialog.show(ctx, SportsNames.sport(sport), actions.map { it.second }) { picked ->
            val reordered = priorities.toMutableList()
            when (actions[picked].first) {
                Action.UP -> if (index > 0) reordered.add(index - 1, reordered.removeAt(index))
                Action.DOWN -> if (index < reordered.lastIndex) reordered.add(index + 1, reordered.removeAt(index))
                Action.REMOVE -> reordered.removeAt(index)
            }
            host.viewLifecycleOwner.lifecycleScope.launch { viewModel.saveSportPriorities(reordered) }
        }
    }

    // ------------------------------------------------------------------ eventos destacados

    private fun renderFeatured(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        rows.addView(hint(ctx.getString(R.string.tv_sports_featured_intro)))

        val addRow = TvOptionsRows.actionRow(
            parent = rows,
            title = "＋ ${ctx.getString(R.string.tv_sports_featured_add)}",
            subtitle = ctx.getString(R.string.tv_sports_featured_add_sub),
            showChevron = true,
            onActivate = {
                startFeaturedCreate()
                goTo(Screen.FeaturedEditor)
            }
        )
        addRow.tag = "${TAG_PREFIX}feat:add"
        rows.addView(addRow)

        if (state.featuredRules.isEmpty()) {
            rows.addView(hint(ctx.getString(R.string.tv_sports_featured_empty)))
            return
        }

        state.featuredRules.forEachIndexed { index, rule ->
            val row = TvOptionsRows.actionRow(
                parent = rows,
                title = featuredRuleLabel(ctx, rule),
                subtitle = featuredRuleSubtitle(ctx, rule),
                showChevron = true,
                onActivate = { showFeaturedRuleActions(ctx, rule, index, state.featuredRules) }
            )
            row.tag = "${TAG_PREFIX}feat:rule:${rule.id}"
            rows.addView(row)
        }
    }

    private fun featuredRuleSubtitle(ctx: Context, rule: SportsFeaturedRule): String {
        val flags = buildList {
            if (rule.excluirJuveniles) add(ctx.getString(R.string.tv_sports_featured_exclude_youth))
            if (rule.excluirFemeninos) add(ctx.getString(R.string.tv_sports_featured_exclude_female))
        }
        return if (flags.isEmpty()) ctx.getString(R.string.tv_sports_featured_rule_all)
        else flags.joinToString(" · ")
    }

    private fun featuredRuleLabel(ctx: Context, rule: SportsFeaturedRule): String =
        listOf(SportsNames.sport(rule.deporte), SportsNames.league(rule.torneo), rule.evento)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { ctx.getString(R.string.tv_sports_featured_rule_edit) }

    private fun showFeaturedRuleActions(
        ctx: Context,
        rule: SportsFeaturedRule,
        index: Int,
        rules: List<SportsFeaturedRule>
    ) {
        refocusAfterMutation = "${TAG_PREFIX}feat:rule:${rule.id}"
        val actions = buildList {
            add(FeatAction.EDIT to "✎ ${ctx.getString(R.string.tv_sports_featured_rule_edit)}")
            if (index > 0) add(FeatAction.UP to "↑ ${ctx.getString(R.string.tv_options_sports_priority_move_up)}")
            if (index < rules.lastIndex) {
                add(FeatAction.DOWN to "↓ ${ctx.getString(R.string.tv_options_sports_priority_move_down)}")
            }
            add(FeatAction.DELETE to "✕ ${ctx.getString(R.string.tv_sports_featured_rule_delete)}")
        }
        TvSettingsChoiceDialog.show(ctx, featuredRuleLabel(ctx, rule), actions.map { it.second }) { picked ->
            when (actions[picked].first) {
                FeatAction.EDIT -> {
                    startFeaturedEdit(rule)
                    goTo(Screen.FeaturedEditor)
                }
                FeatAction.UP, FeatAction.DOWN -> {
                    val reordered = rules.toMutableList()
                    val target = if (actions[picked].first == FeatAction.UP) index - 1 else index + 1
                    reordered.add(target, reordered.removeAt(index))
                    host.viewLifecycleOwner.lifecycleScope.launch { viewModel.saveFeaturedRules(reordered) }
                }
                FeatAction.DELETE -> confirmDeleteFeaturedRule(ctx, rule)
            }
        }
    }

    private fun confirmDeleteFeaturedRule(ctx: Context, rule: SportsFeaturedRule) {
        TvOptionsConfirmDialog.show(
            context = ctx,
            title = ctx.getString(R.string.tv_sports_featured_delete_title),
            message = ctx.getString(R.string.tv_sports_featured_delete_message),
            negativeLabel = ctx.getString(R.string.tv_options_lists_cancel),
            positiveLabel = ctx.getString(R.string.wizard_delete),
            onPositive = {
                val remaining = state.featuredRules.filterNot { it.id == rule.id }
                refocusAfterMutation = "${TAG_PREFIX}feat:add"
                val fromEditor = screen == Screen.FeaturedEditor
                host.viewLifecycleOwner.lifecycleScope.launch {
                    viewModel.saveFeaturedRules(remaining)
                    // Si borrabas desde el propio editor, vuelve a la lista (la regla ya no existe).
                    if (fromEditor && screen == Screen.FeaturedEditor) {
                        startFeaturedCreate()
                        onBack()
                    }
                }
            }
        )
    }

    /** Vacía los campos del editor de regla SIN cambiar de modo (edición ↔ alta). */
    private fun clearFeaturedFields() {
        featuredSelectedSports.clear()
        featuredTournament = ""
        featuredEvent = ""
        featuredExcludeYouth = false
        featuredExcludeFemale = false
    }

    private fun startFeaturedCreate() {
        featuredEditingRuleId = null
        clearFeaturedFields()
        ensureTeamsCatalog()
    }

    private fun startFeaturedEdit(rule: SportsFeaturedRule) {
        featuredEditingRuleId = rule.id
        featuredSelectedSports.clear()
        val known = state.filterSports.firstOrNull { it.equals(rule.deporte, ignoreCase = true) }
        known?.let { featuredSelectedSports.add(it) }
        featuredTournament = rule.torneo
        featuredEvent = rule.evento
        featuredExcludeYouth = rule.excluirJuveniles
        featuredExcludeFemale = rule.excluirFemeninos
        ensureTeamsCatalog()
    }

    private fun renderFeaturedEditor(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        ensureTeamsCatalog()
        val editing = featuredEditingRuleId != null
        onTitleChange(
            ctx.getString(
                if (editing) R.string.tv_sports_featured_editor_edit_title
                else R.string.tv_sports_featured_editor_new_title
            ),
            true
        )
        rows.addView(hint(ctx.getString(R.string.tv_sports_featured_intro)))

        val sportsRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_sports_featured_sports_row),
            trailing = featuredSportsSummary(ctx),
            showChevron = true,
            onActivate = { goTo(Screen.FeaturedSportsSelect) }
        )
        sportsRow.tag = "${TAG_PREFIX}feat:sportsrow"
        rows.addView(sportsRow)

        val tourn = TvOptionsAutocompleteField(
            parent = rows,
            label = ctx.getString(R.string.tv_sports_featured_tournament),
            initialValue = featuredTournament,
            hint = ctx.getString(R.string.tv_sports_featured_tournament_hint),
            fieldTag = "${TAG_PREFIX}feat:tourn",
            onTextChanged = { featuredTournament = it },
            onSuggestionsChanged = { rebindAfterSuggestions() }
        )
        val team = TvOptionsAutocompleteField(
            parent = rows,
            label = ctx.getString(R.string.tv_sports_featured_team),
            initialValue = featuredEvent,
            hint = ctx.getString(R.string.tv_sports_featured_team_hint),
            fieldTag = "${TAG_PREFIX}feat:team",
            onTextChanged = { featuredEvent = it },
            onSuggestionsChanged = { rebindAfterSuggestions() }
        )
        tournamentField = tourn
        teamField = team

        tourn.onPicked = { item ->
            val value = item.tournament.ifBlank { item.displayName }
            tourn.setText(value)
            featuredTournament = value
            if (item.teamOrPlayer.isNotBlank()) {
                team.setText(item.teamOrPlayer)
                featuredEvent = item.teamOrPlayer
            }
            applyItemSports(item)
            refreshSportsRowTrailing(ctx)
        }
        team.onPicked = { item ->
            val value = item.teamOrPlayer.ifBlank { item.displayName }
            team.setText(value)
            featuredEvent = value
            if (item.tournament.isNotBlank()) {
                tourn.setText(item.tournament)
                featuredTournament = item.tournament
            }
            applyItemSports(item)
            refreshSportsRowTrailing(ctx)
        }

        rows.addView(tourn.fieldRow)
        rows.addView(team.fieldRow)

        val youth = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.tv_sports_featured_exclude_youth),
            initiallyOn = featuredExcludeYouth,
            onToggle = { featuredExcludeYouth = it }
        )
        youth.view.tag = "${TAG_PREFIX}feat:youth"
        rows.addView(youth.view)
        val female = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.tv_sports_featured_exclude_female),
            initiallyOn = featuredExcludeFemale,
            onToggle = { featuredExcludeFemale = it }
        )
        female.view.tag = "${TAG_PREFIX}feat:female"
        rows.addView(female.view)

        // "Añadir destacado" / "Guardar cambios" + "Limpiar" (papelera, rojo) en la misma fila.
        val actionsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val save = TvOptionsRows.primaryAction(
            parent = actionsRow,
            label = ctx.getString(
                if (editing) R.string.tv_sports_featured_save_edit else R.string.tv_sports_featured_save_new
            ),
            onActivate = { submitFeaturedRule() }
        )
        save.tag = "${TAG_PREFIX}feat:save"
        actionsRow.addView(save)

        val clear = TvOptionsRows.destructiveAction(
            parent = actionsRow,
            label = ctx.getString(R.string.tv_sports_featured_clear),
            onActivate = {
                // "Limpiar" vacía los campos pero NO cambia de edición a alta.
                clearFeaturedFields()
                render(rows, state, focusFirst = true)
            }
        ).also {
            (it.layoutParams as? LinearLayout.LayoutParams)?.marginStart =
                (12 * ctx.resources.displayMetrics.density).toInt()
        }
        clear.tag = "${TAG_PREFIX}feat:clear"
        actionsRow.addView(clear)
        rows.addView(actionsRow)

        if (editing) {
            val delete = TvOptionsRows.actionRow(
                parent = rows,
                title = ctx.getString(R.string.tv_sports_featured_rule_delete),
                showChevron = false,
                onActivate = {
                    val rule = state.featuredRules.firstOrNull { it.id == featuredEditingRuleId } ?: return@actionRow
                    confirmDeleteFeaturedRule(ctx, rule)
                }
            )
            delete.tag = "${TAG_PREFIX}feat:delete"
            rows.addView(delete)
        }

        pushFeaturedCatalogs()
    }

    private fun refreshSportsRowTrailing(ctx: Context) {
        val rows = rows ?: return
        findByTag(rows, "${TAG_PREFIX}feat:sportsrow")?.let {
            TvOptionsRows.updateTrailing(it, featuredSportsSummary(ctx))
        }
    }

    private fun featuredSportsSummary(ctx: Context): String =
        featuredSelectedSports.joinToString(", ").ifBlank { ctx.getString(R.string.tv_sports_featured_sports_none) }

    private fun applyItemSports(item: SportsAutocompleteItem) {
        val mapped = item.sports.mapNotNull { s ->
            state.filterSports.firstOrNull { it.equals(s, ignoreCase = true) }
        }
        if (mapped.isNotEmpty()) {
            featuredSelectedSports.clear()
            featuredSelectedSports.addAll(mapped)
        }
    }

    private fun pushFeaturedCatalogs() {
        // Autocompletado siempre activo en Opciones TV.
        tournamentField?.setCatalog(leagueItems, autocompleteEnabled = true)
        teamField?.setCatalog(teamItems, autocompleteEnabled = true)
    }

    private fun ensureTeamsCatalog() {
        if (teamsCatalogLoaded) return
        teamsCatalogLoaded = true
        host.viewLifecycleOwner.lifecycleScope.launch {
            val repository = host.requireAppContainer().sportsRepository
            val localTeams = repository.getTeamsLocal()
            val localLeagues = repository.getLeaguesLocal()
            if (localTeams.isNotEmpty() || localLeagues.isNotEmpty()) {
                teamItems = SportsAutocompleteCatalog.fromTeams(localTeams)
                leagueItems = SportsAutocompleteCatalog.fromLeagues(localLeagues)
                if (screen == Screen.FeaturedEditor) pushFeaturedCatalogs()
            }
            val teams = repository.getTeams()
            val leagues = repository.getLeagues()
            teamItems = SportsAutocompleteCatalog.fromTeams(teams)
            leagueItems = SportsAutocompleteCatalog.fromLeagues(leagues)
            if (screen == Screen.FeaturedEditor) pushFeaturedCatalogs()
        }
    }

    private fun submitFeaturedRule() {
        val editingRule = featuredEditingRuleId?.let { id -> state.featuredRules.firstOrNull { it.id == id } }
        // Los campos ya están sincronizados con los drafts vía onTextChanged; recogemos por si acaso.
        tournamentField?.let { featuredTournament = it.currentText() }
        teamField?.let { featuredEvent = it.currentText() }

        host.viewLifecycleOwner.lifecycleScope.launch {
            val result = viewModel.addFeaturedRule(
                selectedSports = featuredSelectedSports.toList(),
                tournament = featuredTournament,
                eventName = featuredEvent,
                excludeYouth = featuredExcludeYouth,
                excludeFemale = featuredExcludeFemale,
                editingRule = editingRule
            )
            if (result.errorMessage != null) {
                Toast.makeText(host.requireContext(), result.errorMessage, Toast.LENGTH_SHORT).show()
                return@launch
            }
            startFeaturedCreate()
            onBack() // volver a la lista de reglas
        }
    }

    private fun renderFeaturedSportsSelect(rows: LinearLayout, ctx: Context, state: SportsSettingsUiState) {
        rows.addView(hint(ctx.getString(R.string.tv_sports_featured_sports_select_hint)))
        val sports = state.filterSports
        if (sports.isEmpty()) {
            rows.addView(hint(ctx.getString(R.string.sports_settings_no_valid_sport)))
            return
        }
        sports.forEach { sport ->
            val row = TvOptionsRows.switchRow(
                parent = rows,
                title = SportsNames.sport(sport),
                checked = isFeaturedSportOn(sport),
                onActivate = {
                    toggleFeaturedSport(sport)
                    findByTag(rows, "${TAG_PREFIX}feat:sel:$sport")?.let {
                        TvOptionsRows.setRowChecked(it, isFeaturedSportOn(sport))
                    }
                }
            )
            row.tag = "${TAG_PREFIX}feat:sel:$sport"
            rows.addView(row)
        }
    }

    private fun isFeaturedSportOn(sport: String): Boolean =
        featuredSelectedSports.any { it.equals(sport, ignoreCase = true) }

    private fun toggleFeaturedSport(sport: String) {
        val existing = featuredSelectedSports.firstOrNull { it.equals(sport, ignoreCase = true) }
        if (existing != null) featuredSelectedSports.remove(existing) else featuredSelectedSports.add(sport)
    }

    // ------------------------------------------------------------------ helpers

    private fun navRow(
        rows: LinearLayout,
        tag: String,
        title: String,
        subtitle: String,
        trailing: String,
        onOpen: () -> Unit
    ): View {
        val row = TvOptionsRows.actionRow(
            parent = rows,
            title = title,
            subtitle = subtitle,
            trailing = trailing,
            showChevron = true,
            onActivate = onOpen
        )
        row.tag = tag
        return row
    }

    private fun channelsSummary(ctx: Context, state: SportsSettingsUiState): String {
        val channels = state.channelSelection.selectedChannelKeys.size
        return ctx.resources.getQuantityString(R.plurals.tv_options_sports_channels_count, channels, channels)
    }

    private fun onOff(ctx: Context, on: Boolean): String =
        ctx.getString(if (on) R.string.tv_options_toggle_on else R.string.tv_options_toggle_off)

    private fun hint(text: String): TextView = TextView(host.requireContext()).apply {
        this.text = text
        setTextColor(host.requireContext().getColor(R.color.text_muted))
        textSize = 14f
        setPadding(8, 12, 8, 12)
        isFocusable = false
        isClickable = false
    }

    private fun toast(resId: Int) {
        Toast.makeText(host.requireContext(), resId, Toast.LENGTH_SHORT).show()
    }

    private fun findByTag(parent: LinearLayout, key: String): View? {
        for (i in 0 until parent.childCount) {
            if (parent.getChildAt(i).tag == key) return parent.getChildAt(i)
        }
        return null
    }

    private enum class Action { UP, DOWN, REMOVE }
    private enum class FeatAction { EDIT, UP, DOWN, DELETE }

    private companion object {
        const val TAG_PREFIX = "sports:"
        const val SAVE_DEBOUNCE_MS = 350L
        /** Filas visibles al abrir una lista larga (categorías / canales) y tamaño de cada página
         *  que se añade al bajar con el selector. */
        const val PAGE_SIZE = 20
        /** Nº de filas antes del final de la ventana en el que se dispara la carga de la siguiente
         *  página (para que no se note el salto). */
        const val LOAD_MORE_AHEAD = 8
    }
}

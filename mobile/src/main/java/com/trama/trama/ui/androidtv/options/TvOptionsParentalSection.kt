package com.trama.trama.ui.androidtv.options

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.parental.ParentalPinDialog
import com.trama.trama.parental.ParentalPinValidator
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.fragments.settings.ConfigViewModel
import com.trama.trama.ui.fragments.settings.ParentalPinRepeatOptions
import com.trama.trama.ui.fragments.settings.ParentalSettingsUiState
import com.trama.trama.ui.fragments.settings.ParentalSettingsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Control parental en Opciones TV. Misma funcionalidad y mismos repositorios/ViewModels que
 * [com.trama.trama.ui.fragments.settings.ParentalSettingsFragment] (móvil): activar con PIN,
 * proteger canales y opciones, cambiar el PIN y elegir los canales bloqueados por categoría. La
 * única variación es la presentación: filas D-pad, y la lista de canales bloqueados en dos
 * subpantallas (categorías, y canales de una categoría) con el mismo patrón que Deportes.
 * El diálogo del PIN es el de móvil: su teclado en pantalla es navegable con el mando.
 *
 * Foco: los cambios de config llegan desde diálogos (PIN) o de toggles; se evita reconstruir la
 * pantalla siempre que baste con actualizar la fila afectada, y cuando hay que reconstruir se
 * devuelve el foco a la última fila enfocada (sin esto el rebuild lo tiraba al rail de secciones).
 */
class TvOptionsParentalSection(
    private val host: Fragment,
    private val onRowsChanged: (TvOptionsFocus.FocusMemo?, TvOptionsFocus.FocusPolicy) -> Unit,
    private val onTitleChange: (title: String, showBack: Boolean) -> Unit
) {

    private sealed class Screen {
        data object Main : Screen()
        data object Channels : Screen()
        data class ChannelDetail(val categoryKey: String) : Screen()
    }

    private val configViewModel: ConfigViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.configViewModelFactory())[ConfigViewModel::class.java]
    }
    private val viewModel: ParentalSettingsViewModel by lazy {
        val container = host.requireAppContainer()
        ViewModelProvider(host, container.parentalSettingsViewModelFactory())[ParentalSettingsViewModel::class.java]
    }

    private var rows: LinearLayout? = null
    private var displayedConfig: AppConfig? = null
    private var state = ParentalSettingsUiState()
    private var screen: Screen = Screen.Main
    private val backStack = ArrayDeque<Screen>()
    private var observing = false
    private var channelSaveJob: Job? = null
    private var categoriesShown = PAGE_SIZE
    private var channelsShown = PAGE_SIZE
    private var lastFocusKey: String? = null

    // Filas de la pantalla principal, para actualizarlas in situ sin reconstruir.
    private var enabledToggle: TvOptionsToggleHandle? = null
    private var protectChannelsToggle: TvOptionsToggleHandle? = null
    private var protectOptionsToggle: TvOptionsToggleHandle? = null
    private var pinRow: View? = null
    private var pinRepeatRow: View? = null
    private var channelsRow: View? = null

    fun bind(rows: LinearLayout) {
        this.rows = rows
        screen = Screen.Main
        backStack.clear()
        ensureObserving()
        render(rows)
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
        channelSaveJob?.cancel()
        channelSaveJob = null
        rows = null
        enabledToggle = null
        protectChannelsToggle = null
        protectOptionsToggle = null
        pinRow = null
        pinRepeatRow = null
        channelsRow = null
    }

    /** BACK dentro de la sección: vuelve a la subpantalla anterior. `false` si ya está en la principal. */
    fun onBack(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        screen = previous
        rows?.let { render(it) }
        onRowsChanged(null, TvOptionsFocus.FocusPolicy.ENTER)
        return true
    }

    private fun goTo(target: Screen) {
        backStack.addLast(screen)
        screen = target
        when (target) {
            Screen.Channels -> categoriesShown = PAGE_SIZE
            is Screen.ChannelDetail -> channelsShown = PAGE_SIZE
            Screen.Main -> Unit
        }
        rows?.let { render(it) }
        onRowsChanged(null, TvOptionsFocus.FocusPolicy.ENTER)
    }

    private fun ensureObserving() {
        if (observing) return
        observing = true
        configViewModel.config.observe(host.viewLifecycleOwner) { config ->
            val previous = displayedConfig
            displayedConfig = config
            if (previous == config) return@observe
            if (screen != Screen.Main) return@observe
            // Primera config real (la pantalla se pintó con valores por defecto) o cambio del
            // conjunto de filas (activar/desactivar añade o quita las de "proteger"): reconstruir.
            if (previous == null || previous.parentalControlEnabled != config.parentalControlEnabled) {
                requestRender()
                return@observe
            }
            // Resto de cambios: actualizar filas in situ, el foco no se mueve.
            protectChannelsToggle?.setChecked(config.parentalProtectChannels)
            protectOptionsToggle?.setChecked(config.parentalProtectOptions)
            pinRepeatRow?.let {
                TvOptionsRows.updateTrailing(it, ParentalPinRepeatOptions.label(host.requireContext(), config.parentalPinRepeatMode))
            }
            if (previous.parentalPin != config.parentalPin) pinRow?.let { bindPinRow(it, config) }
        }
        host.viewLifecycleOwner.lifecycleScope.launch {
            host.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { newState ->
                    val previous = state
                    state = newState
                    if (newState.isLoading) return@collect
                    // Un guardado en curso no debe pisar la selección que el usuario está tocando.
                    if (channelSaveJob != null) return@collect
                    when (screen) {
                        Screen.Main -> channelsRow?.let { bindChannelsRowTrailing(it) }
                        else -> if (previous.channelCategories != newState.channelCategories ||
                            previous.isLoading != newState.isLoading
                        ) {
                            requestRender()
                        }
                    }
                }
            }
        }
    }

    /** Re-render reactivo devolviendo el foco a la fila lógica anterior (REFRESH). */
    private fun requestRender() {
        val rows = rows ?: return
        val memo = TvOptionsFocus.captureFocus(rows)
            ?: lastFocusKey?.let { TvOptionsFocus.FocusMemo(it, -1) }
        render(rows)
        onRowsChanged(memo, TvOptionsFocus.FocusPolicy.REFRESH)
    }

    private fun render(rows: LinearLayout) {
        val ctx = host.requireContext()
        rows.removeAllViews()
        enabledToggle = null
        protectChannelsToggle = null
        protectOptionsToggle = null
        pinRow = null
        pinRepeatRow = null
        channelsRow = null
        when (val s = screen) {
            Screen.Main -> {
                onTitleChange(ctx.getString(R.string.settings_section_parental), false)
                renderMain(rows, ctx)
            }
            Screen.Channels -> {
                onTitleChange(ctx.getString(R.string.parental_settings_channels_title), true)
                renderChannels(rows, ctx)
            }
            is Screen.ChannelDetail -> renderChannelDetail(rows, ctx, s.categoryKey)
        }
    }

    // ------------------------------------------------------------------ principal

    private fun renderMain(rows: LinearLayout, ctx: Context) {
        val config = displayedConfig ?: AppConfig()
        enabledToggle = TvOptionsRows.toggleRow(
            parent = rows,
            title = ctx.getString(R.string.parental_settings_enabled_title),
            subtitle = ctx.getString(R.string.parental_settings_enabled_description),
            initiallyOn = config.parentalControlEnabled,
            onToggle = { checked ->
                if (displayedConfig?.parentalControlEnabled == checked) return@toggleRow
                if (checked) enableParentalControl() else disableParentalControl()
            }
        ).also { it.view.tag = "${TAG_PREFIX}enabled"; add(rows, it.view) }

        // Como en móvil, "proteger canales/opciones" solo tiene sentido con el control activo: en
        // vez de filas deshabilitadas (no existen en TV) se ocultan hasta que se activa.
        if (config.parentalControlEnabled) {
            protectChannelsToggle = TvOptionsRows.toggleRow(
                parent = rows,
                title = ctx.getString(R.string.parental_settings_protect_channels_title),
                subtitle = ctx.getString(R.string.parental_settings_protect_channels_description),
                initiallyOn = config.parentalProtectChannels,
                onToggle = { checked ->
                    if (displayedConfig?.parentalProtectChannels == checked) return@toggleRow
                    configViewModel.setParentalProtectChannels(checked)
                }
            ).also { it.view.tag = "${TAG_PREFIX}protect_channels"; add(rows, it.view) }

            protectOptionsToggle = TvOptionsRows.toggleRow(
                parent = rows,
                title = ctx.getString(R.string.parental_settings_protect_options_title),
                subtitle = ctx.getString(R.string.parental_settings_protect_options_description),
                initiallyOn = config.parentalProtectOptions,
                onToggle = { checked ->
                    if (displayedConfig?.parentalProtectOptions == checked) return@toggleRow
                    configViewModel.setParentalProtectOptions(checked)
                }
            ).also { it.view.tag = "${TAG_PREFIX}protect_options"; add(rows, it.view) }

            // "Volver a pedir el PIN cuando": misma lista y mismo orden que en móvil
            // (ParentalPinRepeatOptions); la elección se guarda en AppConfig.
            pinRepeatRow = TvOptionsRows.actionRow(
                parent = rows,
                title = ctx.getString(R.string.parental_settings_pin_repeat_title),
                trailing = ParentalPinRepeatOptions.label(ctx, config.parentalPinRepeatMode),
                showChevron = true,
                onActivate = {
                    TvSettingsChoiceDialog.show(
                        context = ctx,
                        title = ctx.getString(R.string.parental_settings_pin_repeat_title),
                        options = ParentalPinRepeatOptions.labels(ctx),
                        onSelected = { index ->
                            val mode = ParentalPinRepeatOptions.modeAt(index)
                            if (displayedConfig?.parentalPinRepeatMode != mode) configViewModel.setParentalPinRepeatMode(mode)
                        }
                    )
                }
            ).also { it.tag = "${TAG_PREFIX}pin_repeat"; add(rows, it) }
        }

        pinRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_parental_pin_row_title),
            showChevron = true,
            onActivate = { startPinSetupFlow() }
        ).also {
            it.tag = "${TAG_PREFIX}pin"
            bindPinRow(it, config)
            add(rows, it)
        }

        channelsRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_parental_blocked_channels),
            subtitle = ctx.getString(R.string.parental_settings_channels_hint),
            showChevron = true,
            onActivate = { goTo(Screen.Channels) }
        ).also {
            it.tag = "${TAG_PREFIX}channels"
            bindChannelsRowTrailing(it)
            add(rows, it)
        }
    }

    private fun bindPinRow(row: View, config: AppConfig) {
        val ctx = host.requireContext()
        val hasPin = ParentalPinValidator.isValid(config.parentalPin)
        TvOptionsRows.updateSubtitle(
            row,
            ctx.getString(if (hasPin) R.string.parental_settings_pin_configured else R.string.parental_settings_pin_not_configured)
        )
        TvOptionsRows.updateTrailing(
            row,
            ctx.getString(if (hasPin) R.string.parental_settings_change_pin else R.string.parental_settings_set_pin)
        )
    }

    private fun bindChannelsRowTrailing(row: View) {
        if (state.isLoading) {
            TvOptionsRows.updateTrailing(row, null)
            return
        }
        val blockedCount = state.channelCategories.sumOf { category ->
            category.channels.count { state.channelSelection.isChannelSelected(it.key) }
        }
        TvOptionsRows.updateTrailing(row, blockedCount.toString())
    }

    private fun enableParentalControl() {
        val config = displayedConfig
        if (config != null && ParentalPinValidator.isValid(config.parentalPin)) {
            configViewModel.setParentalControlEnabled(true)
            return
        }
        // Sin PIN válido: primero se define el PIN (diálogo de móvil, navegable con mando). Si se
        // cancela, el toggle vuelve a "desactivado" sin reconstruir la pantalla.
        ParentalPinDialog.showSetup(
            activity = host.requireActivity(),
            onSuccess = { pin ->
                configViewModel.setParentalPin(pin)
                configViewModel.setParentalControlEnabled(true)
                ParentalControlSession.reset()
            },
            onCancel = { enabledToggle?.setChecked(false) }
        )
    }

    private fun disableParentalControl() {
        configViewModel.setParentalControlEnabled(false)
        ParentalControlSession.reset()
    }

    private fun startPinSetupFlow() {
        val storedPin = displayedConfig?.parentalPin
        if (ParentalPinValidator.isValid(storedPin)) {
            ParentalPinDialog.showVerify(
                activity = host.requireActivity(),
                storedPin = storedPin!!,
                message = host.getString(R.string.parental_pin_change_verify_message),
                onSuccess = { showPinSetupDialog() }
            )
        } else {
            showPinSetupDialog()
        }
    }

    private fun showPinSetupDialog() {
        ParentalPinDialog.showSetup(host.requireActivity(), onSuccess = { pin ->
            configViewModel.setParentalPin(pin)
            ParentalControlSession.reset()
        })
    }

    // ------------------------------------------------------------------ canales bloqueados

    private fun renderChannels(rows: LinearLayout, ctx: Context) {
        rows.addView(hint(ctx.getString(R.string.parental_settings_channels_hint)))
        val categories = state.channelCategories
        if (categories.isEmpty()) {
            rows.addView(hint(ctx.getString(R.string.parental_settings_channels_empty)))
            return
        }
        val shown = categoriesShown.coerceAtMost(categories.size)
        for (i in 0 until shown) {
            val category = categories[i]
            val selectedCount = category.channels.count { state.channelSelection.isChannelSelected(it.key) }
            val row = TvOptionsRows.actionRow(
                parent = rows,
                title = category.name,
                subtitle = category.playlistName.takeIf { it.isNotBlank() },
                trailing = "$selectedCount/${category.channels.size}",
                showChevron = true,
                onActivate = { goTo(Screen.ChannelDetail(category.key)) }
            )
            row.tag = "${TAG_PREFIX}cat:${category.key}"
            add(rows, row)
        }
        if (shown < categories.size) {
            add(rows, showMoreRow(rows, ctx) { categoriesShown += PAGE_SIZE })
        }
    }

    private fun renderChannelDetail(rows: LinearLayout, ctx: Context, categoryKey: String) {
        val category = state.channelCategories.firstOrNull { it.key == categoryKey }
        if (category == null) {
            onTitleChange(ctx.getString(R.string.parental_settings_channels_title), true)
            rows.addView(hint(ctx.getString(R.string.parental_settings_channels_empty)))
            return
        }
        onTitleChange(category.name, true)

        val toggleAll = TvOptionsRows.switchRow(
            parent = rows,
            title = ctx.getString(R.string.tv_options_sports_channel_select_all),
            checked = state.channelSelection.isCategoryFullySelected(category),
            onActivate = { setAllChannels(category, !state.channelSelection.isCategoryFullySelected(category)) }
        )
        toggleAll.tag = "${TAG_PREFIX}chan:all"
        add(rows, toggleAll)

        val channels = category.channels
        val shown = channelsShown.coerceAtMost(channels.size)
        for (i in 0 until shown) {
            val channel = channels[i]
            val row = TvOptionsRows.switchRow(
                parent = rows,
                title = channel.name,
                checked = state.channelSelection.isChannelSelected(channel.key),
                onActivate = {
                    setChannel(category, channel.key, !state.channelSelection.isChannelSelected(channel.key))
                }
            )
            row.tag = "${TAG_PREFIX}chan:${channel.key}"
            add(rows, row)
        }
        if (shown < channels.size) {
            add(rows, showMoreRow(rows, ctx) { channelsShown += PAGE_SIZE })
        }
    }

    /** Conmuta un canal SIN reconstruir la pantalla (solo se actualizan los switches afectados). */
    private fun setChannel(category: SportsChannelCategoryOption, channelKey: String, checked: Boolean) {
        val newSelection = state.channelSelection.withChannelSelection(channelKey, checked)
        state = state.copy(channelSelection = newSelection)
        val rows = rows ?: return
        findByTag(rows, "${TAG_PREFIX}chan:$channelKey")?.let { TvOptionsRows.setRowChecked(it, checked) }
        findByTag(rows, "${TAG_PREFIX}chan:all")
            ?.let { TvOptionsRows.setRowChecked(it, newSelection.isCategoryFullySelected(category)) }
        scheduleChannelSave(newSelection)
    }

    private fun setAllChannels(category: SportsChannelCategoryOption, checked: Boolean) {
        val newSelection = state.channelSelection.withCategorySelection(category, checked)
        state = state.copy(channelSelection = newSelection)
        val rows = rows ?: return
        findByTag(rows, "${TAG_PREFIX}chan:all")?.let { TvOptionsRows.setRowChecked(it, checked) }
        category.channels.forEach { channel ->
            findByTag(rows, "${TAG_PREFIX}chan:${channel.key}")
                ?.let { TvOptionsRows.setRowChecked(it, newSelection.isChannelSelected(channel.key)) }
        }
        scheduleChannelSave(newSelection)
    }

    private fun scheduleChannelSave(newSelection: SportsChannelSelection) {
        channelSaveJob?.cancel()
        channelSaveJob = host.viewLifecycleOwner.lifecycleScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            runCatching { viewModel.saveChannelSelection(newSelection) }
            channelSaveJob = null
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Añade una fila focusable y recuerda cuál es la última enfocada (ver [requestRender]). */
    private fun add(rows: LinearLayout, row: View) {
        row.setOnFocusChangeListener { v, hasFocus -> if (hasFocus) (v.tag as? String)?.let { lastFocusKey = it } }
        rows.addView(row)
    }

    private fun showMoreRow(rows: LinearLayout, ctx: Context, onMore: () -> Unit): View =
        TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_options_show_more),
            showChevron = false,
            onActivate = {
                onMore()
                requestRender()
            }
        ).also { it.tag = "${TAG_PREFIX}more" }

    private fun hint(text: String): TextView = TextView(host.requireContext()).apply {
        this.text = text
        setTextColor(host.requireContext().getColor(R.color.text_muted))
        textSize = 14f
        setPadding(8, 12, 8, 12)
        isFocusable = false
        isClickable = false
    }

    private fun findByTag(parent: LinearLayout, key: String): View? {
        for (i in 0 until parent.childCount) {
            if (parent.getChildAt(i).tag == key) return parent.getChildAt(i)
        }
        return null
    }

    companion object {
        private const val TAG_PREFIX = "parental:"
        private const val PAGE_SIZE = 40
        private const val SAVE_DEBOUNCE_MS = 400L
    }
}

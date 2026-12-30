package com.trama.trama.ui.androidtv.options

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.data.analysis.M3ULoader
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.repository.EpgManualRefreshJobStore
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.settings.CatchupEditorOptions
import com.trama.trama.ui.fragments.settings.PlaylistEditorViewModel
import com.trama.trama.ui.fragments.settings.UpdateIntervalOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Editor de lista TV (Opciones v2).
 *
 * El formulario vive en [tvOptionsEditorScroll] y NUNCA se destruye al abrir
 * categorías/EPG (van a [tvOptionsEditorChildHost] vía [childFragmentManager]).
 */
class TvOptionsPlaylistEditorFragment : Fragment() {

    private var playlistId: Long = 0L
    private lateinit var editorViewModel: PlaylistEditorViewModel
    private lateinit var editorScroll: NestedScrollView
    private lateinit var childHost: FrameLayout
    private lateinit var rows: LinearLayout
    private var loadingView: View? = null

    private var existing: PlaylistEntity? = null
    private var formBuilt = false
    private var epgObserved = false
    private var saving = false
    private var deleting = false
    private var epgUpdating = false
    private var epgUpdatePercent = 0
    /**
     * Refresco de la lista en curso. Es un flag y NO `row.isEnabled = false` a propósito: Android
     * no entrega las teclas al `OnKeyListener` de una vista deshabilitada, y toda la navegación
     * D-pad de Opciones TV vive en ese listener ([TvOptionsFocus]) -- deshabilitar la fila enfocada
     * dejaba el foco atrapado en ella hasta que terminaba la actualización. Mismo patrón que
     * [epgUpdating]: se ve el porcentaje y se puede seguir navegando.
     */
    private var listUpdating = false
    private var refreshJobObserved = false
    /** true solo entre que el usuario pulsa "Actualizar lista ahora" y el refresco termina. */
    private var userStartedRefresh = false
    /** Se marca al volver del selector de categorías con una selección distinta a la guardada. */
    private var categoriesChanged = false

    private var storedCategories = StoredCategorySelection(SelectedCategories())
    private var playlistType: PlaylistType = PlaylistType.XTREAM

    private var nameRow: View? = null
    private var typeRow: View? = null
    private var xtreamUrlRow: View? = null
    private var xtreamUserRow: View? = null
    private var xtreamPassRow: View? = null
    private var m3uUrlRow: View? = null
    private var outputFormatRow: View? = null
    private var logoPriorityRow: View? = null
    private var catchupTypeRow: View? = null
    private var catchupDaysRow: View? = null
    private var catchupOffsetRow: View? = null
    private var catchupOffsetHRow: View? = null
    private var catchupOffsetMRow: View? = null
    private var catchupOffsetSRow: View? = null
    private var userAgentRow: View? = null
    private var updateIntervalRow: View? = null
    private var categoriesRow: View? = null
    private var epgAddRow: View? = null
    private val epgSourceRows = mutableListOf<View>()
    private var updateNowRow: View? = null
    private var updateEpgNowRow: View? = null
    private var footerView: View? = null
    private var cancelBtn: View? = null
    private var deleteBtn: View? = null
    private var saveBtn: View? = null

    private var enabledToggle: TvOptionsToggleHandle? = null
    private var includeTvToggle: TvOptionsToggleHandle? = null
    private var includeVodToggle: TvOptionsToggleHandle? = null

    /** Panel jerárquico: pantalla principal (tarjetas de grupo) + una subpantalla por grupo.
     *  Todas se renderizan en [rows] con back-stack propio; los borradores viven en este fragment. */
    private enum class Screen { MAIN, INFO, CONNECTION, CONTENT, UPDATE_EPG, ADVANCED, CATCHUP_OFFSET }
    private var screen: Screen = Screen.MAIN
    private val screenStack = ArrayDeque<Screen>()
    /** Tag de la fila (en cada nivel padre) a la que devolver el foco al retroceder. */
    private val returnTagStack = ArrayDeque<String?>()
    /** Tag de la tarjeta del panel principal desde la que se entró a una subpantalla. */
    private var mainReturnTag: String? = null
    /** Tag de la fila desde la que se abrió un fragment hijo (categorías/EPG), para restaurar foco. */
    private var childReturnTag: String? = null

    private var nameDraft = ""
    private var xtreamUrlDraft = ""
    private var xtreamUserDraft = ""
    private var xtreamPassDraft = ""
    private var m3uUrlDraft = ""
    private var userAgentDraft = ""
    private var enabledDraft = true
    private var includeTvDraft = true
    private var includeVodDraft = true
    private var logoPriority = LogoPriority.PLAYLIST_FIRST
    private var catchupType = CatchupType.NONE
    private var catchupDays = 1
    private var catchupOffsetSecondsDraft = 0
    private var outputFormat = OutputFormat.TS
    private var updateIntervalHours: Int? = 24

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistId = requireArguments().getLong(ARG_PLAYLIST_ID)
        editorViewModel = ViewModelProvider(
            this,
            requireAppContainer().playlistEditorViewModelFactory()
        )[PlaylistEditorViewModel::class.java]

        childFragmentManager.setFragmentResultListener(
            TvOptionsPlaylistCategoriesFragment.REQUEST_KEY,
            this
        ) { _, bundle ->
            val encoded = bundle.getString(TvOptionsPlaylistCategoriesFragment.RESULT_SELECTION)
            if (encoded != null) {
                val newSelection = SelectedCategoriesCodec.decode(encoded)
                if (newSelection.selection != storedCategories.selection ||
                    newSelection.displayOrder != storedCategories.displayOrder
                ) {
                    categoriesChanged = true
                }
                storedCategories = newSelection
                refreshCategoriesSummary()
            }
        }
        childFragmentManager.addOnBackStackChangedListener {
            if (!isAdded) return@addOnBackStackChangedListener
            if (childFragmentManager.backStackEntryCount == 0) {
                childHost.isVisible = false
                editorScroll.isVisible = true
                if (formBuilt) {
                    rebuildEpgRows(editorViewModel.epgSources.value)
                    val ret = childReturnTag
                    childReturnTag = null
                    // Reconstruye la pantalla activa y devuelve el foco a la fila desde la que se
                    // abrió el hijo (categorías / EPG). Un solo camino de foco (renderScreen → bind).
                    if (ret != null) renderScreen(focusTagOverride = ret) else renderScreen(focusFirst = true)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_tv_options_playlist_editor, container, false)
        editorScroll = root.findViewById(R.id.tvOptionsEditorScroll)
        childHost = root.findViewById(R.id.tvOptionsEditorChildHost)
        rows = root.findViewById(R.id.tvOptionsEditorRows)
        loadingView = root.findViewById(R.id.tvOptionsEditorLoading)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observeEpgRefresh()
        if (formBuilt && existing != null) {
            // Vista recreada sin perder drafts en memoria: reconstruir form.
            formBuilt = false
            buildForm(existing!!)
            return
        }
        val cached = existing
        if (cached != null) {
            buildForm(cached)
            return
        }
        showLoadingShell()
        viewLifecycleOwner.lifecycleScope.launch {
            val playlist = withContext(Dispatchers.IO) {
                requireAppContainer().playlistRepository.getPlaylistById(playlistId)
            }
            if (!isAdded) return@launch
            if (playlist == null) {
                Toast.makeText(requireContext(), R.string.wizard_generic_error, Toast.LENGTH_SHORT).show()
                closeEditor()
                return@launch
            }
            existing = playlist
            editorViewModel.load(playlistId)
            applyInitialState(playlist)
            buildForm(playlist)
        }
    }

    override fun onDestroyView() {
        formBuilt = false
        epgObserved = false
        clearRowRefs()
        loadingView = null
        super.onDestroyView()
    }

    /**
     * BACK del host:
     * 1) salir del teclado
     * 2) si hay hijo (categorías/EPG) → delegar / pop
     * 3) si estamos en una subpantalla del panel → volver a la pantalla anterior
     * 4) raíz del editor: salir; si hay cambios sin guardar, confirmar antes de descartar
     */
    fun onHostBack(): Boolean {
        if (exitEditingTextIfNeeded()) return true
        if (childFragmentManager.backStackEntryCount > 0) {
            val child = childFragmentManager.findFragmentById(R.id.tvOptionsEditorChildHost)
            when (child) {
                is TvOptionsPlaylistCategoriesFragment -> return child.onHostBack()
                is TvOptionsEpgEditorFragment -> return child.onHostBack()
                else -> {
                    childFragmentManager.popBackStack()
                    return true
                }
            }
        }
        if (goBackScreen()) return true
        // Raíz del editor.
        if (isDirty()) {
            TvOptionsConfirmDialog.show(
                context = requireContext(),
                title = getString(R.string.tv_options_editor_discard_title),
                message = getString(R.string.tv_options_editor_discard_message),
                negativeLabel = getString(R.string.tv_options_editor_discard_keep),
                positiveLabel = getString(R.string.tv_options_editor_discard_confirm),
                onPositive = { closeEditor() }
            )
        } else {
            closeEditor()
        }
        return true
    }

    /** ¿Hay cambios en el borrador aún sin persistir? (Las fuentes EPG se guardan al instante y no
     *  cuentan como borrador.) Se comparan valores crudos contra la lista guardada. */
    private fun isDirty(): Boolean {
        val base = existing ?: return false
        if (!formBuilt) return false
        if (categoriesChanged) return true
        captureDraftFromUi()
        if (nameDraft.trim() != base.name) return true
        if (enabledDraft != base.enabled) return true
        if (playlistType != base.type) return true
        if (includeTvDraft != base.includeTv) return true
        if (includeVodDraft != base.includeVod) return true
        if (logoPriority != base.logoPriority) return true
        if (catchupType != base.catchupType) return true
        if (catchupDays != base.catchupDurationDays.coerceAtLeast(1)) return true
        if (catchupOffsetSecondsDraft != base.catchupOffsetSeconds.coerceAtLeast(0)) return true
        if (userAgentDraft.trim().ifBlank { null } != base.userAgent) return true
        if (updateIntervalHours != base.updateIntervalHours) return true
        return if (playlistType == PlaylistType.XTREAM) {
            xtreamUrlDraft.trim() != base.serverUrl?.trim().orEmpty() ||
                xtreamUserDraft.trim() != base.username?.trim().orEmpty() ||
                xtreamPassDraft.trim() != base.password?.trim().orEmpty() ||
                outputFormat != (base.outputFormat ?: OutputFormat.TS)
        } else {
            m3uUrlDraft.trim() != base.m3uUrl?.trim().orEmpty()
        }
    }

    private fun showLoadingShell() {
        rows.removeAllViews()
        editorScroll.isVisible = false
        loadingView?.isVisible = true
    }

    private fun applyInitialState(playlist: PlaylistEntity) {
        playlistType = playlist.type
        nameDraft = playlist.name
        xtreamUrlDraft = playlist.serverUrl.orEmpty()
        xtreamUserDraft = playlist.username.orEmpty()
        xtreamPassDraft = playlist.password.orEmpty()
        m3uUrlDraft = playlist.m3uUrl.orEmpty()
        userAgentDraft = playlist.userAgent.orEmpty()
        enabledDraft = playlist.enabled
        includeTvDraft = playlist.includeTv
        includeVodDraft = playlist.includeVod
        logoPriority = playlist.logoPriority
        catchupType = playlist.catchupType
        catchupDays = playlist.catchupDurationDays.coerceAtLeast(1)
        catchupOffsetSecondsDraft = playlist.catchupOffsetSeconds.coerceAtLeast(0)
        outputFormat = playlist.outputFormat ?: OutputFormat.TS
        updateIntervalHours = playlist.updateIntervalHours
        storedCategories = SelectedCategoriesCodec.decode(playlist.selectedCategories)
    }

    private fun buildForm(playlist: PlaylistEntity, initialScreen: Screen = Screen.MAIN) {
        if (formBuilt) return
        formBuilt = true
        clearRowRefs()
        rows.removeAllViews()
        loadingView?.isVisible = false
        editorScroll.isVisible = true
        val ctx = requireContext()

        // Se construyen TODAS las filas hoja una vez (sin añadirlas a `rows`: eso lo hace
        // renderScreen según la subpantalla). Sus valores/estado se conservan aunque estén
        // desmontadas de la vista, así "Atrás" nunca pierde cambios.
        nameRow = field(ctx.getString(R.string.form_playlist_name_label), nameDraft, ctx.getString(R.string.form_playlist_name_hint))
        typeRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_options_editor_type),
            trailing = typeLabel(playlistType),
            showChevron = true,
            onActivate = { pickPlaylistType() }
        )
        enabledToggle = TvOptionsRows.toggleRow(
            rows, ctx.getString(R.string.tv_options_lists_enabled),
            initiallyOn = enabledDraft, onToggle = { enabledDraft = it }
        )
        buildConnectionRows(ctx)
        includeTvToggle = TvOptionsRows.toggleRow(
            rows, ctx.getString(R.string.form_include_tv),
            initiallyOn = includeTvDraft, onToggle = { includeTvDraft = it }
        )
        includeVodToggle = TvOptionsRows.toggleRow(
            rows, ctx.getString(R.string.form_include_vod),
            initiallyOn = includeVodDraft, onToggle = { includeVodDraft = it }
        )
        categoriesRow = TvOptionsRows.actionRow(
            parent = rows,
            title = ctx.getString(R.string.tv_options_editor_manage_categories),
            trailing = categoriesSummary(),
            showChevron = true,
            onActivate = { openCategories() }
        ).also { it.tag = TAG_CATEGORIES }
        logoPriorityRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_logo_priority),
            trailing = logoPriorityLabel(logoPriority), showChevron = true, onActivate = { pickLogoPriority() }
        )
        catchupTypeRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_type_label),
            trailing = catchupTypeLabel(catchupType), showChevron = true, onActivate = { pickCatchupType() }
        )
        catchupDaysRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_duration_days),
            trailing = catchupDays.toString(), showChevron = true, onActivate = { pickCatchupDays() }
        )
        // Desplazamiento de inicio de catch-up: una fila resumen (HH:MM:SS) que abre una
        // subpantalla con tres selectores. Mismos rangos que el editor móvil (CatchupEditorOptions);
        // se persiste como `catchupOffsetSeconds`.
        catchupOffsetRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_start_offset),
            subtitle = ctx.getString(R.string.tv_options_editor_offset_sub),
            trailing = offsetSummary(), showChevron = true,
            onActivate = { goToGroup(Screen.CATCHUP_OFFSET, TAG_CATCHUP_OFFSET) }
        ).also { it.tag = TAG_CATCHUP_OFFSET }
        catchupOffsetHRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_offset_hours),
            trailing = (catchupOffsetSecondsDraft / 3600).toString(), showChevron = true,
            onActivate = { pickCatchupOffset(OffsetUnit.HOURS) }
        )
        catchupOffsetMRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_offset_minutes),
            trailing = ((catchupOffsetSecondsDraft % 3600) / 60).toString(), showChevron = true,
            onActivate = { pickCatchupOffset(OffsetUnit.MINUTES) }
        )
        catchupOffsetSRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_catchup_offset_seconds),
            trailing = (catchupOffsetSecondsDraft % 60).toString(), showChevron = true,
            onActivate = { pickCatchupOffset(OffsetUnit.SECONDS) }
        )
        userAgentRow = field(
            ctx.getString(R.string.editor_user_agent), userAgentDraft, ctx.getString(R.string.editor_user_agent_hint)
        )
        updateIntervalRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_update_interval),
            trailing = UpdateIntervalOptions.labels(ctx)[UpdateIntervalOptions.indexOf(updateIntervalHours)],
            showChevron = true, onActivate = { pickUpdateInterval() }
        )
        epgAddRow = TvOptionsRows.actionRow(
            parent = rows, title = "＋ ${ctx.getString(R.string.tv_options_lists_add_epg)}",
            showChevron = true, onActivate = { openEpgEditor(0L) }
        ).also { it.tag = TAG_EPG_ADD }
        updateNowRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_update_now),
            subtitle = ctx.getString(R.string.tv_options_editor_update_now_sub),
            showChevron = true, onActivate = { updateNow() }
        )
        updateEpgNowRow = TvOptionsRows.actionRow(
            parent = rows, title = ctx.getString(R.string.editor_epg_update_now),
            subtitle = ctx.getString(R.string.tv_options_editor_epg_now_sub),
            showChevron = true, onActivate = { updateEpgNow() }
        )
        // Fila recién (re)construida con una actualización de EPG ya en marcha: enseña su porcentaje.
        showEpgRunningOnRow()

        val footer = layoutInflater.inflate(R.layout.item_tv_options_footer_actions, rows, false)
        footerView = footer
        cancelBtn = footer.findViewById(R.id.btnTvOptionsCancel)
        deleteBtn = footer.findViewById(R.id.btnTvOptionsDelete)
        saveBtn = footer.findViewById(R.id.btnTvOptionsSave)
        TvOptionsRows.wireActivate(cancelBtn!!) { closeEditor() }
        TvOptionsRows.wireActivate(deleteBtn!!) { confirmDelete() }
        TvOptionsRows.wireActivate(saveBtn!!) { saveAndClose() }

        rebuildEpgRows(editorViewModel.epgSources.value)
        observeEpgSources()
        observeRefreshJob()

        screen = initialScreen
        screenStack.clear()
        returnTagStack.clear()
        if (initialScreen != Screen.MAIN) {
            screenStack.addLast(Screen.MAIN)
            returnTagStack.addLast(mainReturnTag)
        }
        // El editor acaba de abrirse (o de reconstruirse): el foco debe aterrizar en la primera
        // fila real. `focusOverlay(EDITOR)` del shell corre mientras aún está la pantalla de carga,
        // así que sin esto el foco se queda en el botón "‹" y la lista no queda seleccionada.
        renderScreen(focusFirst = true)
    }

    private fun buildConnectionRows(ctx: android.content.Context) {
        xtreamUrlRow = null
        xtreamUserRow = null
        xtreamPassRow = null
        m3uUrlRow = null
        outputFormatRow = null
        if (playlistType == PlaylistType.XTREAM) {
            xtreamUrlRow = field(
                ctx.getString(R.string.form_server_url), xtreamUrlDraft, ctx.getString(R.string.form_xtream_url_hint)
            )
            xtreamUserRow = field(ctx.getString(R.string.form_user_hint), xtreamUserDraft)
            // Contraseña oculta por defecto (antes se mostraba en texto plano). El almacenamiento
            // no cambia — solo el tipo de entrada del campo.
            xtreamPassRow = TvOptionsRows.fieldRow(
                parent = rows,
                label = ctx.getString(R.string.form_password_hint),
                initialValue = xtreamPassDraft,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            )
            outputFormatRow = TvOptionsRows.actionRow(
                parent = rows, title = ctx.getString(R.string.form_output_format),
                trailing = outputFormatLabel(outputFormat), showChevron = true, onActivate = { pickOutputFormat() }
            )
        } else {
            m3uUrlRow = field(
                ctx.getString(R.string.form_m3u_url), m3uUrlDraft, ctx.getString(R.string.form_m3u_file_hint)
            )
        }
    }

    // ------------------------------------------------------------ panel jerárquico

    private fun renderScreen(focusTagOverride: String? = null, focusFirst: Boolean = false) {
        if (!formBuilt) return
        val ctx = context ?: return
        // El foco se captura ANTES de `removeAllViews()`: al vaciar el contenedor Android saca el
        // foco de la vista enfocada. [TvOptionsFocus.bind] hace la reposición determinista.
        val captured = TvOptionsFocus.captureFocus(rows)
        rows.removeAllViews()
        when (screen) {
            Screen.MAIN -> renderMain(ctx)
            Screen.INFO -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_editor_info)))
                addRow(nameRow); addRow(typeRow); addRow(enabledToggle?.view)
            }
            Screen.CONNECTION -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_editor_group_connection)))
                if (playlistType == PlaylistType.XTREAM) {
                    addRow(xtreamUrlRow); addRow(xtreamUserRow); addRow(xtreamPassRow); addRow(outputFormatRow)
                } else {
                    addRow(m3uUrlRow)
                }
            }
            Screen.CONTENT -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_editor_content)))
                addRow(includeTvToggle?.view); addRow(includeVodToggle?.view); addRow(categoriesRow)
            }
            Screen.UPDATE_EPG -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_editor_group_update_epg)))
                addRow(updateIntervalRow)
                addRow(updateNowRow); addRow(updateEpgNowRow)
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.editor_section_epg_sources)))
                epgSourceRows.forEach { addRow(it) }
                addRow(epgAddRow)
            }
            Screen.ADVANCED -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.tv_options_editor_advanced)))
                addRow(logoPriorityRow); addRow(catchupTypeRow); addRow(catchupDaysRow)
                addRow(catchupOffsetRow); addRow(userAgentRow)
            }
            Screen.CATCHUP_OFFSET -> {
                rows.addView(TvOptionsRows.header(rows, ctx.getString(R.string.editor_catchup_start_offset)))
                addRow(catchupOffsetHRow); addRow(catchupOffsetMRow); addRow(catchupOffsetSRow)
            }
        }
        val memo = when {
            focusTagOverride != null -> TvOptionsFocus.FocusMemo(focusTagOverride, -1)
            focusFirst -> null
            else -> captured
        }
        val policy = if (focusTagOverride != null || focusFirst) {
            TvOptionsFocus.FocusPolicy.ENTER
        } else {
            TvOptionsFocus.FocusPolicy.REFRESH
        }
        TvOptionsFocus.bind(
            container = rows,
            items = collectFocusables(),
            memo = memo,
            policy = policy,
            // ↑ en la primera fila → breadcrumb "‹" del overlay (nunca se queda atrapado el foco).
            onExitUp = { (parentFragment as? TvOptionsFragment)?.focusOverlayBack() == true },
            siblings = footerSiblings()
        )
    }

    private fun renderMain(ctx: android.content.Context) {
        captureDraftFromUi()
        rows.addView(
            navCard(
                TAG_GROUP_INFO, ctx.getString(R.string.tv_options_editor_info),
                ctx.getString(R.string.tv_options_editor_info_sub), infoSummary()
            ) { goToGroup(Screen.INFO, TAG_GROUP_INFO) }
        )
        rows.addView(
            navCard(
                TAG_GROUP_CONNECTION, ctx.getString(R.string.tv_options_editor_group_connection),
                ctx.getString(
                    if (playlistType == PlaylistType.XTREAM) R.string.tv_options_editor_connection_sub_xtream
                    else R.string.tv_options_editor_connection_sub_m3u
                ),
                connectionSummary()
            ) { goToGroup(Screen.CONNECTION, TAG_GROUP_CONNECTION) }
        )
        rows.addView(
            navCard(
                TAG_GROUP_CONTENT, ctx.getString(R.string.tv_options_editor_content),
                ctx.getString(R.string.tv_options_editor_content_sub), contentSummary()
            ) { goToGroup(Screen.CONTENT, TAG_GROUP_CONTENT) }
        )
        rows.addView(
            navCard(
                TAG_GROUP_UPDATE_EPG, ctx.getString(R.string.tv_options_editor_group_update_epg),
                ctx.getString(R.string.tv_options_editor_update_epg_sub), updateEpgSummary()
            ) { goToGroup(Screen.UPDATE_EPG, TAG_GROUP_UPDATE_EPG) }
        )
        rows.addView(
            navCard(
                TAG_GROUP_ADVANCED, ctx.getString(R.string.tv_options_editor_advanced),
                ctx.getString(R.string.tv_options_editor_advanced_sub), advancedSummary()
            ) { goToGroup(Screen.ADVANCED, TAG_GROUP_ADVANCED) }
        )
        footerView?.let { addRow(it) }
    }

    private fun navCard(tag: String, title: String, subtitle: String, summary: String, onOpen: () -> Unit): View =
        TvOptionsRows.actionRow(
            parent = rows, title = title, subtitle = subtitle, trailing = summary,
            showChevron = true, onActivate = onOpen
        ).also { it.tag = tag }

    private fun goToGroup(target: Screen, returnTag: String) {
        captureDraftFromUi()
        screenStack.addLast(screen)
        returnTagStack.addLast(returnTag)
        mainReturnTag = returnTag
        screen = target
        renderScreen(focusFirst = true)
    }

    /** BACK dentro del panel jerárquico. `true` si consumió (estaba en una subpantalla). */
    private fun goBackScreen(): Boolean {
        if (screen == Screen.MAIN) return false
        captureDraftFromUi()
        screen = screenStack.removeLastOrNull() ?: Screen.MAIN
        val focusTag = returnTagStack.removeLastOrNull()
        renderScreen(focusTagOverride = focusTag)
        return true
    }

    private fun addRow(v: View?) {
        v ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        rows.addView(v)
    }

    private fun findRowByTag(tag: String): View? {
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (child.tag == tag) return child
        }
        return null
    }

    private fun rebuildEpgRows(sources: List<EpgSourceEntity>) {
        epgSourceRows.clear()
        val ctx = context ?: return
        val reorderable = sources.size > 1
        sources.forEachIndexed { index, source ->
            val subtitle = if (source.enabled) {
                source.url
            } else {
                ctx.getString(R.string.tv_options_epg_source_disabled, source.url)
            }
            epgSourceRows.add(
                TvOptionsRows.actionRow(
                    parent = rows,
                    title = source.name,
                    subtitle = subtitle,
                    trailing = if (reorderable) (index + 1).toString() else null,
                    showChevron = true,
                    onActivate = {
                        if (reorderable) {
                            showEpgSourceActions(ctx, source, index, sources)
                        } else {
                            openEpgEditor(source.id)
                        }
                    }
                ).also { it.tag = "epgsrc:${source.id}" }
            )
        }
    }

    /** Editar / reordenar una fuente EPG (solo cuando hay 2+). Mismo patrón que Prioridad deportes. */
    private fun showEpgSourceActions(
        ctx: android.content.Context,
        source: EpgSourceEntity,
        index: Int,
        sources: List<EpgSourceEntity>
    ) {
        val actions = buildList {
            add(EpgAction.EDIT to ctx.getString(R.string.tv_options_epg_source_edit))
            if (index > 0) add(EpgAction.UP to ctx.getString(R.string.tv_options_sports_priority_move_up))
            if (index < sources.lastIndex) {
                add(EpgAction.DOWN to ctx.getString(R.string.tv_options_sports_priority_move_down))
            }
        }
        TvSettingsChoiceDialog.show(ctx, source.name, actions.map { it.second }) { picked ->
            when (actions[picked].first) {
                EpgAction.EDIT -> openEpgEditor(source.id)
                EpgAction.UP, EpgAction.DOWN -> {
                    val reordered = sources.toMutableList()
                    val target = if (actions[picked].first == EpgAction.UP) index - 1 else index + 1
                    reordered.add(target, reordered.removeAt(index))
                    editorViewModel.updateEpgSourcePositions(reordered)
                }
            }
        }
    }

    private enum class EpgAction { EDIT, UP, DOWN }

    // ------------------------------------------------------------ resúmenes dinámicos

    private fun infoSummary(): String {
        val stateLabel = getString(
            if (enabledDraft) R.string.tv_options_editor_summary_active
            else R.string.tv_options_editor_summary_inactive
        )
        return "${typeLabel(playlistType)} · $stateLabel"
    }

    private fun connectionSummary(): String {
        val raw = (if (playlistType == PlaylistType.XTREAM) xtreamUrlDraft else m3uUrlDraft).trim()
        if (raw.isBlank()) return getString(R.string.tv_options_editor_summary_not_set)
        return runCatching { raw.toUri().host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: raw.take(40)
    }

    private fun contentSummary(): String {
        val cats = storedCategories.selection.live.size +
            storedCategories.selection.vod.size +
            storedCategories.selection.series.size
        return resources.getQuantityString(
            R.plurals.tv_options_editor_content_summary, cats,
            onOffLabel(includeTvDraft), onOffLabel(includeVodDraft), cats
        )
    }

    private fun updateEpgSummary(): String {
        val ctx = context ?: return ""
        val interval = UpdateIntervalOptions.labels(ctx)[UpdateIntervalOptions.indexOf(updateIntervalHours)]
        val sources = editorViewModel.epgSources.value.size
        return ctx.resources.getQuantityString(R.plurals.tv_options_editor_update_epg_summary, sources, interval, sources)
    }

    private fun advancedSummary(): String = listOf(
        logoPriorityLabel(logoPriority),
        catchupTypeLabel(catchupType)
    ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank {
        getString(R.string.tv_options_editor_advanced_none)
    }

    private fun onOffLabel(on: Boolean): String =
        getString(if (on) R.string.tv_options_toggle_on else R.string.tv_options_toggle_off)

    private fun field(label: String, value: String, hint: String? = null): View =
        TvOptionsRows.fieldRow(rows, label, value, hint)

    /** Filas focusables de la pantalla actual. Del pie de acciones solo "Guardar" entra en la
     *  columna ↑/↓; Cancelar/Eliminar van como hermanos horizontales ([footerSiblings]). */
    private fun collectFocusables(): List<View> {
        val focusables = mutableListOf<View>()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (child === footerView) {
                saveBtn?.takeIf { it.isVisible && it.isFocusable }?.let { focusables.add(it) }
            } else if (child.isFocusable && child.isVisible) {
                focusables.add(child)
            }
        }
        return focusables
    }

    /** Cancelar / Eliminar: solo alcanzables con ←/→ desde "Guardar". */
    private fun footerSiblings(): Map<View, List<View>> {
        val save = saveBtn ?: return emptyMap()
        if (footerView?.parent !== rows) return emptyMap()
        return mapOf(save to listOfNotNull(cancelBtn, deleteBtn).filter { it.isVisible && it.isFocusable })
    }

    private fun categoriesSummary(): String {
        val count = storedCategories.selection.live.size +
            storedCategories.selection.vod.size +
            storedCategories.selection.series.size
        return resources.getQuantityString(R.plurals.tv_options_editor_categories_summary, count, count)
    }

    private fun refreshCategoriesSummary() {
        categoriesRow?.let { TvOptionsRows.updateTrailing(it, categoriesSummary()) }
        if (screen == Screen.MAIN) renderScreen()
    }

    private fun observeEpgSources() {
        if (epgObserved) return
        epgObserved = true
        viewLifecycleOwner.lifecycleScope.launch {
            editorViewModel.epgSources.collect { sources ->
                if (formBuilt && editorScroll.isVisible) {
                    refreshEpgSection(sources)
                }
            }
        }
    }

    private fun refreshEpgSection(sources: List<EpgSourceEntity>) {
        if (!formBuilt) return
        rebuildEpgRows(sources)
        if (screen == Screen.UPDATE_EPG || screen == Screen.MAIN) renderScreen()
    }

    /**
     * Feedback de «Actualizar lista»: refleja el estado de [PlaylistEditorViewModel.refreshJob] en
     * la fila. Los avisos (toast) y el `acknowledge` SOLO se muestran si el refresco lo inició el
     * usuario en esta sesión ([userStartedRefresh]); un refresco en segundo plano (auto-update al
     * abrir la app, programado…) no debe parecer que "abrir la lista la actualiza".
     */
    private fun observeRefreshJob() {
        if (refreshJobObserved) return
        refreshJobObserved = true
        viewLifecycleOwner.lifecycleScope.launch {
            editorViewModel.refreshJob.collect { job ->
                if (!formBuilt) return@collect
                val row = updateNowRow ?: return@collect
                when (job.phase) {
                    PlaylistRefreshJobStore.Phase.RUNNING -> {
                        listUpdating = true
                        TvOptionsRows.updateTrailing(
                            row,
                            getString(R.string.tv_options_editor_update_running, job.progress.coerceIn(0, 100))
                        )
                    }
                    PlaylistRefreshJobStore.Phase.SUCCESS -> {
                        listUpdating = false
                        TvOptionsRows.updateTrailing(row, null)
                        if (userStartedRefresh) {
                            userStartedRefresh = false
                            // Sin toast: "Lista actualizada" lo enseña la banda global (check
                            // verde, ver SyncNoticeCenter), también si ya se salió de esta pantalla.
                            editorViewModel.acknowledgeRefreshResult()
                        }
                    }
                    PlaylistRefreshJobStore.Phase.ERROR -> {
                        listUpdating = false
                        TvOptionsRows.updateTrailing(row, null)
                        if (userStartedRefresh) {
                            userStartedRefresh = false
                            if (isAdded) {
                                Toast.makeText(
                                    requireContext(),
                                    R.string.playlist_update_connection_error,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            editorViewModel.acknowledgeRefreshResult()
                        }
                    }
                    PlaylistRefreshJobStore.Phase.IDLE -> {
                        if (!job.isRunning) {
                            listUpdating = false
                            TvOptionsRows.updateTrailing(row, null)
                        }
                    }
                }
            }
        }
    }

    private fun openChild(fragment: Fragment) {
        captureDraftFromUi()
        childFragmentManager.beginTransaction()
            .replace(R.id.tvOptionsEditorChildHost, fragment)
            .addToBackStack(CHILD_BACK_STACK)
            .commit()
        editorScroll.isVisible = false
        childHost.isVisible = true
        childHost.post {
            // Red de seguridad: los hijos (categorías / EPG) colocan su propio foco. Solo actuamos
            // si el hijo aún no ha enfocado nada, para no competir con su post.
            if (childHost.findFocus() == null) {
                TvOptionsFocus.firstFocusableChild(childHost)?.requestFocus()
                    ?: childHost.requestFocus()
            }
        }
    }

    private fun openCategories() {
        childReturnTag = TAG_CATEGORIES
        openChild(
            TvOptionsPlaylistCategoriesFragment.newInstance(
                playlistId,
                SelectedCategoriesCodec.encode(storedCategories)
            )
        )
    }

    private fun openEpgEditor(sourceId: Long) {
        childReturnTag = if (sourceId == 0L) TAG_EPG_ADD else "epgsrc:$sourceId"
        openChild(TvOptionsEpgEditorFragment.newInstance(playlistId, sourceId))
    }

    private fun captureDraftFromUi() {
        nameRow?.let { nameDraft = TvOptionsRows.fieldValue(it) }
        xtreamUrlRow?.let { xtreamUrlDraft = TvOptionsRows.fieldValue(it) }
        xtreamUserRow?.let { xtreamUserDraft = TvOptionsRows.fieldValue(it) }
        xtreamPassRow?.let { xtreamPassDraft = TvOptionsRows.fieldValue(it) }
        m3uUrlRow?.let { m3uUrlDraft = TvOptionsRows.fieldValue(it) }
        userAgentRow?.let { userAgentDraft = TvOptionsRows.fieldValue(it) }
        enabledToggle?.let { enabledDraft = it.isChecked() }
        includeTvToggle?.let { includeTvDraft = it.isChecked() }
        includeVodToggle?.let { includeVodDraft = it.isChecked() }
    }

    private fun pickPlaylistType() {
        val options = listOf(
            getString(R.string.playlist_type_xtream),
            getString(R.string.playlist_type_m3u)
        )
        TvSettingsChoiceDialog.show(
            requireContext(),
            getString(R.string.playlist_type_selector_title),
            options
        ) { i ->
            val newType = if (i == 0) PlaylistType.XTREAM else PlaylistType.M3U
            if (newType == playlistType) return@show
            captureDraftFromUi()
            playlistType = newType
            existing = existing?.copy(type = newType)
            formBuilt = false
            // Reconstruye (los campos de conexión dependen del tipo) y deja al usuario en la
            // subpantalla Información, desde donde acaba de cambiar el tipo.
            existing?.let { buildForm(it, Screen.INFO) }
        }
    }

    private fun pickOutputFormat() {
        val options = OutputFormat.entries.map { outputFormatLabel(it) }
        TvSettingsChoiceDialog.show(requireContext(), getString(R.string.form_output_format), options) { i ->
            outputFormat = OutputFormat.entries[i]
            outputFormatRow?.let { TvOptionsRows.updateTrailing(it, outputFormatLabel(outputFormat)) }
        }
    }

    private fun pickLogoPriority() {
        val options = listOf(
            getString(R.string.editor_logo_playlist),
            getString(R.string.editor_logo_epg)
        )
        TvSettingsChoiceDialog.show(requireContext(), getString(R.string.editor_logo_priority), options) { i ->
            logoPriority = LogoPriority.fromSpinnerIndex(i)
            logoPriorityRow?.let { TvOptionsRows.updateTrailing(it, logoPriorityLabel(logoPriority)) }
        }
    }

    private fun pickCatchupType() {
        val options = listOf(
            getString(R.string.editor_catchup_none),
            getString(R.string.editor_catchup_xtream)
        )
        TvSettingsChoiceDialog.show(requireContext(), getString(R.string.editor_catchup_type_label), options) { i ->
            catchupType = CatchupType.fromEditorSpinnerIndex(i)
            catchupTypeRow?.let { TvOptionsRows.updateTrailing(it, catchupTypeLabel(catchupType)) }
        }
    }

    private fun pickCatchupDays() {
        TvSettingsChoiceDialog.show(
            requireContext(),
            getString(R.string.editor_catchup_duration_days),
            CatchupEditorOptions.durationLabels()
        ) { i ->
            catchupDays = CatchupEditorOptions.durationDaysAt(i)
            catchupDaysRow?.let { TvOptionsRows.updateTrailing(it, catchupDays.toString()) }
        }
    }

    private fun pickUpdateInterval() {
        val labels = UpdateIntervalOptions.labels(requireContext())
        TvSettingsChoiceDialog.show(requireContext(), getString(R.string.editor_update_interval), labels) { i ->
            updateIntervalHours = UpdateIntervalOptions.hoursAt(i)
            updateIntervalRow?.let { TvOptionsRows.updateTrailing(it, labels[i]) }
        }
    }

    private enum class OffsetUnit { HOURS, MINUTES, SECONDS }

    private fun pickCatchupOffset(unit: OffsetUnit) {
        val total = catchupOffsetSecondsDraft
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val (titleRes, labels) = when (unit) {
            OffsetUnit.HOURS -> R.string.editor_catchup_offset_hours to CatchupEditorOptions.hoursLabels()
            OffsetUnit.MINUTES -> R.string.editor_catchup_offset_minutes to CatchupEditorOptions.minutesLabels()
            OffsetUnit.SECONDS -> R.string.editor_catchup_offset_seconds to CatchupEditorOptions.secondsLabels()
        }
        TvSettingsChoiceDialog.show(requireContext(), getString(titleRes), labels) { i ->
            val nh = if (unit == OffsetUnit.HOURS) CatchupEditorOptions.hoursAt(i) else h
            val nm = if (unit == OffsetUnit.MINUTES) CatchupEditorOptions.minutesAt(i) else m
            val ns = if (unit == OffsetUnit.SECONDS) CatchupEditorOptions.secondsAt(i) else s
            catchupOffsetSecondsDraft = nh * 3600 + nm * 60 + ns
            catchupOffsetHRow?.let { TvOptionsRows.updateTrailing(it, nh.toString()) }
            catchupOffsetMRow?.let { TvOptionsRows.updateTrailing(it, nm.toString()) }
            catchupOffsetSRow?.let { TvOptionsRows.updateTrailing(it, ns.toString()) }
            catchupOffsetRow?.let { TvOptionsRows.updateTrailing(it, offsetSummary()) }
        }
    }

    private fun offsetSummary(): String {
        val t = catchupOffsetSecondsDraft
        return "%02d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60)
    }

    private fun updateNow() {
        // Guarda contra activación fantasma: solo si la fila está realmente en pantalla y enfocada.
        val row = updateNowRow ?: return
        if (!row.isShown || !row.hasFocus()) return
        // Ya hay un refresco en marcha (la fila sigue activa para poder navegar): no relanzar.
        if (listUpdating) return
        val playlist = existing ?: return
        // F2.1: "Actualizar lista ahora" refresca la lista YA GUARDADA desde su servidor. NO
        // persiste el borrador del formulario (eso lo hace "Guardar cambios"). Antes llamaba a
        // persist(refreshCatalog = true) → escribía todos los cambios sin confirmación.
        if (isDirty()) {
            Toast.makeText(
                requireContext(),
                R.string.tv_options_editor_update_now_dirty,
                Toast.LENGTH_LONG
            ).show()
        }
        // Sin toast: el aviso "Actualizando…" ya lo da la banda de sincronización (SyncBannerView).
        userStartedRefresh = true
        editorViewModel.startRefresh(playlist)
    }

    /** «Actualizar EPG ahora»: refresco de todas las fuentes EPG de la lista (misma operación que
     *  el botón dedicado del editor móvil), independiente del refresco del catálogo de la lista. */
    private fun updateEpgNow() {
        val row = updateEpgNowRow ?: return
        if (!row.isShown || !row.hasFocus()) return
        if (epgUpdating) return
        val active = editorViewModel.epgSources.value.filter { it.enabled && it.url.isNotBlank() }
        if (active.isEmpty()) {
            Toast.makeText(requireContext(), R.string.editor_epg_update_no_sources, Toast.LENGTH_SHORT).show()
            return
        }
        // Sin toast: "Actualizando guía EPG…" ya lo enseña la banda de sincronización (SyncBannerView).
        // El trabajo NO corre en esta pantalla (ver EpgManualRefreshJobStore): salir del editor o
        // de Opciones ya no lo cancela. Aquí solo se pide; el progreso llega por observeEpgRefresh().
        requireAppContainer().epgManualRefreshJobStore.start(playlistId, existing?.userAgent)
    }

    /**
     * Progreso y resultado de «Actualizar EPG ahora». Se engancha cada vez que se crea la vista:
     * si se vuelve a esta pantalla con la actualización aún en marcha, recupera su porcentaje.
     */
    private fun observeEpgRefresh() {
        val store = requireAppContainer().epgManualRefreshJobStore
        viewLifecycleOwner.lifecycleScope.launch {
            store.observe(playlistId).collect { job ->
                when (job.phase) {
                    EpgManualRefreshJobStore.Phase.RUNNING -> {
                        epgUpdating = true
                        epgUpdatePercent = job.percent
                        showEpgRunningOnRow()
                    }
                    EpgManualRefreshJobStore.Phase.FINISHED -> {
                        epgUpdating = false
                        updateEpgNowRow?.let { TvOptionsRows.updateTrailing(it, null) }
                        val result = job.result
                        // El éxito ("Guía EPG actualizada") lo enseña la banda global con su check
                        // verde; aquí solo quedan los casos que la banda no cuenta.
                        val errorRes = when {
                            result == null -> R.string.editor_epg_update_error
                            result.noSources -> R.string.editor_epg_update_no_sources
                            result.isFullSuccess -> null
                            else -> R.string.editor_epg_update_error
                        }
                        errorRes?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show() }
                        store.acknowledge(playlistId)
                    }
                    EpgManualRefreshJobStore.Phase.IDLE -> {
                        if (epgUpdating) {
                            epgUpdating = false
                            updateEpgNowRow?.let { TvOptionsRows.updateTrailing(it, null) }
                        }
                    }
                }
            }
        }
    }

    private fun showEpgRunningOnRow() {
        if (!epgUpdating) return
        updateEpgNowRow?.let {
            TvOptionsRows.updateTrailing(it, getString(R.string.tv_options_editor_update_running, epgUpdatePercent))
        }
    }

    private fun saveAndClose() {
        persist(refreshCatalog = null, closeAfter = true)
    }

    private fun persist(refreshCatalog: Boolean?, closeAfter: Boolean) {
        if (saving) return
        val base = existing ?: return
        captureDraftFromUi()
        val name = nameDraft.trim()
        if (name.isBlank()) {
            Toast.makeText(requireContext(), R.string.form_playlist_name_hint, Toast.LENGTH_SHORT).show()
            nameRow?.requestFocus()
            return
        }
        if (!validateConnection()) return

        viewLifecycleOwner.lifecycleScope.launch {
            val isDuplicate = withContext(Dispatchers.IO) {
                requireAppContainer().playlistRepository.isNameTaken(name, excludeId = playlistId)
            }
            if (isDuplicate) {
                Toast.makeText(requireContext(), R.string.form_error_name_duplicate, Toast.LENGTH_SHORT).show()
                nameRow?.requestFocus()
                return@launch
            }

            saving = true
            saveBtn?.isEnabled = false
            Toast.makeText(requireContext(), R.string.tv_options_editor_saving, Toast.LENGTH_SHORT).show()

            if (playlistType == PlaylistType.M3U && m3uUrlDraft.trim() != base.m3uUrl?.trim().orEmpty()) {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        M3ULoader().validateHeader(m3uUrlDraft.trim())
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
                if (!ok) {
                    saving = false
                    saveBtn?.isEnabled = true
                    Toast.makeText(requireContext(), R.string.form_error_invalid_m3u, Toast.LENGTH_SHORT).show()
                    return@launch
                }
            }

            val draft = buildDraft(base, name)
            val stored = storedCategories
            val remote = refreshCatalog ?: needsRemoteRefresh(base, draft)
            editorViewModel.persistPlaylist(
                playlist = draft,
                stored = stored,
                clearContentCache = remote,
                onSuccess = { saved ->
                    existing = saved
                    playlistType = saved.type
                    categoriesChanged = false
                    saving = false
                    saveBtn?.isEnabled = true
                    if (remote) {
                        editorViewModel.startRefresh(saved)
                    } else {
                        requireAppContainer().playlistCatalogInvalidator.invalidateAll()
                    }
                    editorViewModel.updateAutoUpdateSettings(autoUpdate = false, updateIntervalHours = updateIntervalHours)
                    Toast.makeText(requireContext(), R.string.wizard_saved, Toast.LENGTH_SHORT).show()
                    if (closeAfter) closeEditor()
                },
                onError = {
                    saving = false
                    saveBtn?.isEnabled = true
                    Toast.makeText(requireContext(), R.string.wizard_generic_error, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun validateConnection(): Boolean {
        return if (playlistType == PlaylistType.XTREAM) {
            when {
                xtreamUrlDraft.isBlank() || xtreamUserDraft.isBlank() || xtreamPassDraft.isBlank() -> {
                    Toast.makeText(requireContext(), R.string.form_error_xtream_incomplete, Toast.LENGTH_SHORT).show()
                    false
                }
                !PlaylistUrlHelper.isValidServerUrl(xtreamUrlDraft) -> {
                    Toast.makeText(requireContext(), R.string.form_error_invalid_url, Toast.LENGTH_SHORT).show()
                    false
                }
                else -> true
            }
        } else {
            when {
                m3uUrlDraft.isBlank() -> {
                    Toast.makeText(requireContext(), R.string.form_error_m3u_required, Toast.LENGTH_SHORT).show()
                    false
                }
                !PlaylistUrlHelper.isValidM3uSource(m3uUrlDraft) -> {
                    Toast.makeText(requireContext(), R.string.form_error_invalid_url, Toast.LENGTH_SHORT).show()
                    false
                }
                else -> true
            }
        }
    }

    private fun buildDraft(base: PlaylistEntity, name: String): PlaylistEntity {
        val userAgent = userAgentDraft.trim().ifBlank { null }
        val storedEncoded = SelectedCategoriesCodec.encode(storedCategories)
        return if (playlistType == PlaylistType.XTREAM) {
            base.copy(
                name = name,
                type = PlaylistType.XTREAM,
                enabled = enabledDraft,
                serverUrl = PlaylistUrlHelper.normalizeHttpUrl(xtreamUrlDraft),
                username = xtreamUserDraft.trim(),
                password = xtreamPassDraft.trim(),
                m3uUrl = null,
                outputFormat = outputFormat,
                includeTv = includeTvDraft,
                includeVod = includeVodDraft,
                includeLive = includeTvDraft,
                logoPriority = logoPriority,
                catchupType = catchupType,
                catchupDurationDays = catchupDays,
                catchupOffsetSeconds = catchupOffsetSecondsDraft,
                userAgent = userAgent,
                autoUpdate = false,
                updateIntervalHours = updateIntervalHours,
                selectedCategories = storedEncoded,
                epgUrl = null
            )
        } else {
            val raw = m3uUrlDraft.trim()
            val m3u = if (raw.startsWith("file://", true) || raw.startsWith("/")) {
                raw
            } else {
                PlaylistUrlHelper.normalizeHttpUrl(raw)
            }
            base.copy(
                name = name,
                type = PlaylistType.M3U,
                enabled = enabledDraft,
                m3uUrl = m3u,
                serverUrl = null,
                username = null,
                password = null,
                includeTv = includeTvDraft,
                includeVod = includeVodDraft,
                includeLive = includeTvDraft,
                logoPriority = logoPriority,
                catchupType = catchupType,
                catchupDurationDays = catchupDays,
                catchupOffsetSeconds = catchupOffsetSecondsDraft,
                userAgent = userAgent,
                autoUpdate = false,
                updateIntervalHours = updateIntervalHours,
                selectedCategories = storedEncoded,
                epgUrl = null
            )
        }
    }

    private fun needsRemoteRefresh(before: PlaylistEntity, after: PlaylistEntity): Boolean {
        if (before.type != after.type) return true
        if (before.serverUrl?.trim() != after.serverUrl?.trim()) return true
        if (before.username?.trim() != after.username?.trim()) return true
        if (before.password != after.password) return true
        if (before.m3uUrl?.trim() != after.m3uUrl?.trim()) return true
        if (before.includeTv != after.includeTv) return true
        if (before.includeVod != after.includeVod) return true
        return false
    }

    private fun confirmDelete() {
        if (deleting) return
        val playlist = existing ?: return
        TvOptionsConfirmDialog.show(
            context = requireContext(),
            title = getString(R.string.wizard_delete_title),
            message = getString(R.string.wizard_delete_message),
            negativeLabel = getString(R.string.tv_options_lists_cancel),
            positiveLabel = getString(R.string.wizard_delete),
            onPositive = {
                viewLifecycleOwner.lifecycleScope.launch {
                    deleting = true
                    val container = requireAppContainer()
                    withContext(Dispatchers.IO) {
                        container.playlistRefreshJobStore.cancelRefresh(playlist.id)
                        container.playlistRepository.deletePlaylist(playlist)
                    }
                    if (!isAdded) return@launch
                    container.playlistCatalogInvalidator.invalidateAll()
                    Toast.makeText(requireContext(), R.string.wizard_deleted, Toast.LENGTH_SHORT).show()
                    closeEditor()
                }
            }
        )
    }

    private fun closeEditor() {
        (parentFragment as? TvOptionsFragment)?.closeOverlayFromChild()
            ?: parentFragmentManager.popBackStack()
    }

    /** ↑ desde la primera fila del editor / editor EPG → flecha "‹" del overlay ("Editar lista"). */
    fun focusBreadcrumb(): Boolean =
        (parentFragment as? TvOptionsFragment)?.focusOverlayBack() ?: false

    private fun exitEditingTextIfNeeded(): Boolean {
        val focused = activity?.currentFocus
        if (focused is EditText && focused.isCursorVisible) {
            val row = focused.parent as? View
            TvOptionsFocus.exitEditMode(focused)
            row?.requestFocus()
            return true
        }
        return false
    }

    private fun clearRowRefs() {
        nameRow = null
        typeRow = null
        xtreamUrlRow = null
        xtreamUserRow = null
        xtreamPassRow = null
        m3uUrlRow = null
        outputFormatRow = null
        logoPriorityRow = null
        catchupTypeRow = null
        catchupDaysRow = null
        catchupOffsetHRow = null
        catchupOffsetMRow = null
        catchupOffsetRow = null
        catchupOffsetSRow = null
        userAgentRow = null
        updateIntervalRow = null
        categoriesRow = null
        epgAddRow = null
        epgSourceRows.clear()
        updateNowRow = null
        updateEpgNowRow = null
        footerView = null
        cancelBtn = null
        deleteBtn = null
        saveBtn = null
        enabledToggle = null
        includeTvToggle = null
        includeVodToggle = null
    }

    private fun typeLabel(type: PlaylistType): String = when (type) {
        PlaylistType.XTREAM -> getString(R.string.playlist_type_xtream)
        PlaylistType.M3U -> getString(R.string.playlist_type_m3u)
    }

    private fun outputFormatLabel(format: OutputFormat): String = when (format) {
        OutputFormat.TS -> getString(R.string.form_output_ts)
        OutputFormat.TS_LIVE -> getString(R.string.form_output_ts_live)
        OutputFormat.M3U8 -> getString(R.string.form_output_m3u8)
    }

    private fun logoPriorityLabel(priority: LogoPriority): String = when (priority) {
        LogoPriority.PLAYLIST_FIRST -> getString(R.string.editor_logo_playlist)
        LogoPriority.EPG_FIRST -> getString(R.string.editor_logo_epg)
    }

    private fun catchupTypeLabel(type: CatchupType): String = when (type) {
        CatchupType.XTREAM_CODES -> getString(R.string.editor_catchup_xtream)
        else -> getString(R.string.editor_catchup_none)
    }

    companion object {
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val CHILD_BACK_STACK = "tv_options_editor_child"

        private const val TAG_GROUP_INFO = "grp:info"
        private const val TAG_GROUP_CONNECTION = "grp:connection"
        private const val TAG_GROUP_CONTENT = "grp:content"
        private const val TAG_GROUP_UPDATE_EPG = "grp:updateepg"
        private const val TAG_GROUP_ADVANCED = "grp:advanced"
        private const val TAG_CATEGORIES = "row:categories"
        private const val TAG_EPG_ADD = "row:epgadd"
        private const val TAG_CATCHUP_OFFSET = "row:catchupoffset"

        fun newInstance(playlistId: Long) = TvOptionsPlaylistEditorFragment().apply {
            arguments = Bundle().apply { putLong(ARG_PLAYLIST_ID, playlistId) }
        }
    }
}

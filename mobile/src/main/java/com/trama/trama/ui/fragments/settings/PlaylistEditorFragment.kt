package com.trama.trama.ui.fragments.settings

import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.SelectedCategories
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.repository.EpgManualRefreshJobStore
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.data.repository.PlaylistUpdatePolicy
import com.trama.trama.data.worker.PlaylistUpdateScheduler
import com.trama.trama.databinding.FragmentPlaylistEditorBinding
import com.trama.trama.databinding.ViewEditorCatchupTypeBinding
import com.trama.trama.databinding.ViewEditorLogoPriorityBinding
import com.trama.trama.databinding.ViewEditorUpdateSettingsBinding
import com.trama.trama.databinding.ViewEditorUserAgentBinding
import com.trama.trama.ui.common.PlaylistDiagnosticsFormatter
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.AccordionSectionGroup
import com.trama.trama.ui.components.AccordionSectionView
import com.trama.trama.ui.components.PlaylistFormView
import com.trama.trama.ui.components.PlaylistNameFieldView
import com.trama.trama.ui.components.ReorderableCategorySelectionView
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SettingsFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaylistEditorFragment :
    BaseFragment<FragmentPlaylistEditorBinding>(FragmentPlaylistEditorBinding::inflate) {

    private lateinit var editorViewModel: PlaylistEditorViewModel

    private lateinit var nameFieldView: PlaylistNameFieldView
    private lateinit var formView: PlaylistFormView
    private lateinit var categoryView: ReorderableCategorySelectionView
    private lateinit var logoPriorityBinding: ViewEditorLogoPriorityBinding
    private lateinit var catchupBinding: ViewEditorCatchupTypeBinding
    private lateinit var userAgentBinding: ViewEditorUserAgentBinding
    private lateinit var updateBinding: ViewEditorUpdateSettingsBinding

    private lateinit var epgAdapter: EpgSourceAdapter
    private var epgTouchHelper: ItemTouchHelper? = null
    private var isEpgUpdateInProgress = false
    private val accordionGroup = AccordionSectionGroup()
    private var hasPopulatedEditor = false
    private var categoriesBound = false
    private var pendingCategorySelection: String? = null
    private var suppressAutoPersist = false
    private var autoPersistJob: Job? = null
    private var categoryPersistJob: Job? = null
    private var categoryBindJob: Job? = null

    private var playlistId: Long = 0L
    private var existingPlaylist: PlaylistEntity? = null
    private var suppressUpdatePersist = false

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            tryNavigateBack()
        }
    }

    companion object {
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val EPG_EDITOR_BACK_STACK = "epg_source_editor"
        private const val AUTO_PERSIST_DEBOUNCE_MS = 400L
        private const val CATEGORY_PERSIST_DEBOUNCE_MS = 200L

        fun newInstance(playlistId: Long) = PlaylistEditorFragment().apply {
            arguments = android.os.Bundle().apply {
                putLong(ARG_PLAYLIST_ID, playlistId)
            }
        }
    }

    override fun initComponents() {
        playlistId = arguments?.getLong(ARG_PLAYLIST_ID)
            ?: throw IllegalStateException(getString(R.string.error_playlist_id_required))

        val container = requireAppContainer()

        editorViewModel = ViewModelProvider(
            this,
            container.playlistEditorViewModelFactory()
        )[PlaylistEditorViewModel::class.java]

        setupAccordionSections()
        // Spinners deben existir antes de cualquier refreshSectionSummaries (p. ej. bindCategories).
        setupSpinners()
        setupEpgList()
    }

    override fun initUi() {
        binding.tvDelete.visibility = View.VISIBLE
        backPressedCallback.isEnabled = true
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)
        editorViewModel.load(playlistId)
        observeState()
        loadContentDiagnostics()
    }

    override fun initListeners() {
        binding.tvDelete.setOnClickListener { confirmDeletePlaylist() }
        updateBinding.btnUpdateNow.setOnClickListener { triggerManualUpdate() }
        updateBinding.spUpdateInterval.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                refreshSectionSummaries()
                persistUpdateSettings()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupAccordionSections() {
        nameFieldView = PlaylistNameFieldView(requireContext()).apply {
            hideFieldLabel()
        }
        formView = PlaylistFormView(requireContext()).apply {
            setEmbeddedInAccordion(true)
        }
        categoryView = ReorderableCategorySelectionView(requireContext()).apply {
            configureForAccordionEditor()
        }

        logoPriorityBinding = ViewEditorLogoPriorityBinding.inflate(
            LayoutInflater.from(requireContext())
        )
        catchupBinding = ViewEditorCatchupTypeBinding.inflate(
            LayoutInflater.from(requireContext())
        )
        userAgentBinding = ViewEditorUserAgentBinding.inflate(
            LayoutInflater.from(requireContext())
        )
        updateBinding = ViewEditorUpdateSettingsBinding.inflate(
            LayoutInflater.from(requireContext())
        )

        configureSection(
            binding.sectionName,
            getString(R.string.editor_section_name),
            nameFieldView,
            R.drawable.ic_rename
        )
        configureSection(
            binding.sectionConnection,
            getString(R.string.editor_section_connection),
            formView,
            R.drawable.ic_url
        )
        configureSection(
            binding.sectionLogoPriority,
            getString(R.string.editor_logo_priority),
            logoPriorityBinding.root,
            R.drawable.ic_image
        )
        configureSection(
            binding.sectionCatchup,
            getString(R.string.editor_catchup_type),
            catchupBinding.root,
            R.drawable.ic_video
        )
        configureSection(
            binding.sectionUserAgent,
            getString(R.string.editor_user_agent),
            userAgentBinding.root,
            R.drawable.ic_user
        )
        configureSection(
            binding.sectionUpdate,
            getString(R.string.editor_section_update),
            updateBinding.root,
            R.drawable.ic_refresh
        )
        configureSection(
            binding.sectionCategories,
            getString(R.string.editor_section_categories),
            categoryView,
            R.drawable.ic_drag
        )

        binding.sectionEpgSources.setTitle(getString(R.string.editor_section_epg_sources))
        binding.sectionEpgSources.setIcon(R.drawable.ic_television_guide)
        val epgContent = LayoutInflater.from(requireContext())
            .inflate(R.layout.view_epg_sources_section, binding.sectionEpgSources.contentContainer(), false)
        binding.sectionEpgSources.contentContainer().addView(epgContent)
        binding.sectionEpgSources.setExpanded(false)

        listOf(
            binding.sectionName,
            binding.sectionConnection,
            binding.sectionEpgSources,
            binding.sectionLogoPriority,
            binding.sectionCatchup,
            binding.sectionUserAgent,
            binding.sectionUpdate
        ).forEach { accordionGroup.register(it) }
        accordionGroup.register(binding.sectionCategories) {
            ensureCategoriesBound()
        }

        nameFieldView.setOnChangedListener {
            refreshSectionSummaries()
            scheduleAutoPersist()
        }
        formView.setOnFieldsChangedListener {
            refreshSectionSummaries()
            scheduleAutoPersist()
        }
        categoryView.setOnSelectionChangedListener {
            categoryBindJob?.cancel()
            refreshSectionSummaries()
            scheduleCategoryPersist()
        }
        userAgentBinding.etUserAgent.doAfterTextChanged {
            refreshSectionSummaries()
            scheduleAutoPersist()
        }
    }

    private fun configureSection(
        section: AccordionSectionView,
        title: String,
        content: View,
        @DrawableRes icon: Int
    ) {
        section.setTitle(title)
        section.setIcon(icon)
        section.setContentView(content)
        section.setExpanded(false)
    }

    private fun refreshSectionSummaries() {
        val name = nameFieldView.getName()
        binding.sectionName.setSummary(
            name.ifBlank { getString(R.string.editor_summary_empty) }
        )
        binding.sectionConnection.setSummary(formView.getConnectionSummary())

        binding.sectionLogoPriority.setSummary(
            spinnerItemText(logoPriorityBinding.spLogoPriority)
                ?: getString(R.string.editor_summary_empty)
        )

        val catchupTypeName = spinnerItemText(catchupBinding.spCatchupType)
            ?: getString(R.string.editor_summary_empty)
        val catchupDays = CatchupEditorOptions.durationDaysAt(
            catchupBinding.spCatchupDurationDays.selectedItemPosition
        )
        val catchupDaysLabel = resources.getQuantityString(
            R.plurals.editor_catchup_summary_days,
            catchupDays,
            catchupDays
        )
        binding.sectionCatchup.setSummary("$catchupTypeName · $catchupDaysLabel")

        val userAgent = userAgentBinding.etUserAgent.text.toString().trim()
        binding.sectionUserAgent.setSummary(
            userAgent.ifBlank { getString(R.string.editor_summary_user_agent_default) }
        )

        val categoryCount = selectedCategoryCount()
        binding.sectionCategories.setSummary(
            resources.getQuantityString(R.plurals.editor_summary_categories, categoryCount, categoryCount)
        )

        refreshUpdateSummary()
    }

    private fun spinnerItemText(spinner: android.widget.Spinner): String? {
        val adapter = spinner.adapter ?: return null
        val position = spinner.selectedItemPosition
        if (position < 0 || position >= adapter.count) return null
        return adapter.getItem(position)?.toString()
    }

    private fun refreshUpdateSummary() {
        val intervalIndex = updateBinding.spUpdateInterval.selectedItemPosition
        val hours = UpdateIntervalOptions.hoursAt(intervalIndex)
        val summary = when (hours) {
            null -> getString(R.string.editor_summary_update_none)
            PlaylistUpdatePolicy.ON_APP_OPEN_HOURS -> getString(R.string.editor_summary_update_on_open)
            else -> getString(R.string.editor_summary_update_hours, hours)
        }
        binding.sectionUpdate.setSummary(summary)
    }

    private fun persistUpdateSettings() {
        if (suppressUpdatePersist || existingPlaylist == null) return
        // "Al abrir la app" es ya una opción del desplegable; el campo antiguo queda siempre a false.
        val autoUpdate = false
        val updateIntervalHours = UpdateIntervalOptions.hoursAt(
            updateBinding.spUpdateInterval.selectedItemPosition
        )
        editorViewModel.updateAutoUpdateSettings(
            autoUpdate = autoUpdate,
            updateIntervalHours = updateIntervalHours
        )
        existingPlaylist = existingPlaylist?.copy(
            autoUpdate = autoUpdate,
            updateIntervalHours = updateIntervalHours
        )
        PlaylistUpdateScheduler.ensureScheduled(requireContext())
    }

    private fun refreshEpgSummary(sourceCount: Int, activeCount: Int) {
        binding.sectionEpgSources.setSummary(
            if (sourceCount == 0) {
                getString(R.string.editor_summary_epg_none)
            } else {
                val sourcesLabel = resources.getQuantityString(
                    R.plurals.editor_summary_epg_sources,
                    sourceCount,
                    sourceCount
                )
                val activeLabel = resources.getQuantityString(
                    R.plurals.editor_summary_epg_active,
                    activeCount,
                    activeCount
                )
                "$sourcesLabel · $activeLabel"
            }
        )
    }

    private fun setupEpgList() {
        val epgContent = binding.sectionEpgSources.contentContainer().getChildAt(0)
        val epgRecycler = epgContent.findViewById<RecyclerView>(R.id.rvEpgSources)
        val btnAddEpg = epgContent.findViewById<Button>(R.id.btnAddEpgSource)
        val btnUpdateEpg = epgContent.findViewById<View>(R.id.btnUpdateEpgNow)
        val epgUpdateProgress = epgContent.findViewById<ProgressBar>(R.id.epgUpdateProgressBar)

        epgAdapter = EpgSourceAdapter(
            onClick = { source -> openEpgSourceEditor(source.id) },
            onToggleEnabled = { source, enabled ->
                editorViewModel.updateEpgSourceEnabled(source, enabled)
            },
            onDelete = { source -> confirmDeleteEpgSource(source) },
            onStartDrag = { holder ->
                epgAdapter.onDragStarted()
                epgTouchHelper?.startDrag(holder)
            }
        )

        epgRecycler.layoutManager = LinearLayoutManager(requireContext())
        epgRecycler.adapter = epgAdapter
        epgRecycler.isNestedScrollingEnabled = false

        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                epgAdapter.onItemMove(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                editorViewModel.updateEpgSourcePositions(epgAdapter.currentList)
                epgAdapter.onDragFinished()
            }
        }
        epgTouchHelper = ItemTouchHelper(callback).also { it.attachToRecyclerView(epgRecycler) }

        btnAddEpg.setOnClickListener { openEpgSourceEditor(0L) }
        btnUpdateEpg.setOnClickListener {
            triggerManualEpgUpdate(btnUpdateEpg, epgUpdateProgress)
        }
        observeManualEpgUpdate(btnUpdateEpg, epgUpdateProgress)
    }

    /**
     * Progreso y resultado de «Actualizar EPG»: el trabajo corre fuera de esta pantalla (ver
     * EpgManualRefreshJobStore), así que cerrarla ya no lo cancela; al volver con la actualización
     * aún en marcha se recupera su barra.
     */
    private fun observeManualEpgUpdate(updateButton: View, progressBar: ProgressBar) {
        val store = requireAppContainer().epgManualRefreshJobStore
        viewLifecycleOwner.lifecycleScope.launch {
            store.observe(playlistId).collect { job ->
                when (job.phase) {
                    EpgManualRefreshJobStore.Phase.RUNNING -> {
                        isEpgUpdateInProgress = true
                        updateButton.isEnabled = false
                        progressBar.visibility = View.VISIBLE
                        progressBar.progress = job.percent
                    }
                    EpgManualRefreshJobStore.Phase.FINISHED -> {
                        isEpgUpdateInProgress = false
                        updateButton.isEnabled = true
                        progressBar.visibility = View.GONE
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
                        if (isEpgUpdateInProgress) {
                            isEpgUpdateInProgress = false
                            updateButton.isEnabled = true
                            progressBar.visibility = View.GONE
                        }
                    }
                }
            }
        }
    }

    /** Mismo feedback que «Actualizar lista» ([handleRefreshJob]): solo la barra verde, sin texto. */
    private fun triggerManualEpgUpdate(updateButton: View, progressBar: ProgressBar) {
        if (isEpgUpdateInProgress) return

        val activeSources = editorViewModel.epgSources.value
            .filter { it.enabled && it.url.isNotBlank() }
        if (activeSources.isEmpty()) {
            Toast.makeText(requireContext(), R.string.editor_epg_update_no_sources, Toast.LENGTH_SHORT).show()
            return
        }

        // Solo se pide: el progreso y el resultado llegan por observeManualEpgUpdate().
        requireAppContainer().epgManualRefreshJobStore.start(playlistId, existingPlaylist?.userAgent)
    }

    private fun setupSpinnerSummaryListeners() {
        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                refreshSectionSummaries()
                scheduleAutoPersist()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        logoPriorityBinding.spLogoPriority.onItemSelectedListener = listener
        catchupBinding.spCatchupType.onItemSelectedListener = listener
        catchupBinding.spCatchupDurationDays.onItemSelectedListener = listener
        catchupBinding.spCatchupOffsetHours.onItemSelectedListener = listener
        catchupBinding.spCatchupOffsetMinutes.onItemSelectedListener = listener
        catchupBinding.spCatchupOffsetSeconds.onItemSelectedListener = listener
    }

    private fun setupSpinners() {
        SpinnerHelper.setItems(
            requireContext(),
            logoPriorityBinding.spLogoPriority,
            listOf(
                getString(R.string.editor_logo_playlist),
                getString(R.string.editor_logo_epg)
            ),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            catchupBinding.spCatchupType,
            listOf(
                getString(R.string.editor_catchup_none),
                getString(R.string.editor_catchup_xtream)
            ),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            catchupBinding.spCatchupDurationDays,
            CatchupEditorOptions.durationLabels(),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            catchupBinding.spCatchupOffsetHours,
            CatchupEditorOptions.hoursLabels(),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            catchupBinding.spCatchupOffsetMinutes,
            CatchupEditorOptions.minutesLabels(),
            SpinnerHelper.Theme.DARK
        )
        SpinnerHelper.setItems(
            requireContext(),
            catchupBinding.spCatchupOffsetSeconds,
            CatchupEditorOptions.secondsLabels(),
            SpinnerHelper.Theme.DARK
        )
        setupSpinnerSummaryListeners()
        SpinnerHelper.setItems(
            requireContext(),
            updateBinding.spUpdateInterval,
            UpdateIntervalOptions.labels(requireContext()),
            SpinnerHelper.Theme.DARK
        )
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    editorViewModel.playlist.collect { playlist ->
                        if (playlist == null) return@collect
                        existingPlaylist = playlist
                        if (!hasPopulatedEditor) {
                            suppressAutoPersist = true
                            populateEditor(playlist)
                            pendingCategorySelection = playlist.selectedCategories
                            hasPopulatedEditor = true
                            catchupBinding.root.post { suppressAutoPersist = false }
                        }
                    }
                }
                launch {
                    editorViewModel.epgSources.collect { sources ->
                        epgAdapter.submitSources(sources)
                        val emptyView = binding.sectionEpgSources.contentContainer()
                            .findViewById<View>(R.id.tvEpgEmpty)
                        val recycler = binding.sectionEpgSources.contentContainer()
                            .findViewById<RecyclerView>(R.id.rvEpgSources)
                        val isEmpty = sources.isEmpty()
                        emptyView.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        recycler.visibility = if (isEmpty) View.GONE else View.VISIBLE
                        refreshEpgSummary(sources.size, sources.count { it.enabled })
                    }
                }
                launch {
                    editorViewModel.loadError.collect { error ->
                        if (error != null) {
                            Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
                            navigateBackForced()
                        }
                    }
                }
                launch {
                    editorViewModel.refreshJob.collect { job ->
                        handleRefreshJob(job)
                    }
                }
            }
        }
    }

    private fun handleRefreshJob(job: PlaylistRefreshJobStore.JobState) {
        when (job.phase) {
            PlaylistRefreshJobStore.Phase.RUNNING -> {
                binding.sectionUpdate.setExpanded(true)
                updateBinding.updateProgressBar.visibility = View.VISIBLE
                updateBinding.updateProgressBar.progress = job.progress.coerceIn(0, 100)
                updateBinding.btnUpdateNow.isEnabled = false
            }
            PlaylistRefreshJobStore.Phase.SUCCESS -> {
                updateBinding.updateProgressBar.visibility = View.GONE
                updateBinding.btnUpdateNow.isEnabled = true
                viewLifecycleOwner.lifecycleScope.launch {
                    editorViewModel.reloadPlaylist()
                    val playlist = editorViewModel.playlist.value ?: return@launch
                    existingPlaylist = playlist
                    pendingCategorySelection = playlist.selectedCategories
                    categoriesBound = false
                    bindCategories(playlist.selectedCategories)
                    refreshSectionSummaries()
                    loadContentDiagnostics()
                    requireAppContainer().epgPreloadService.preloadPlaylist(
                        playlist.id,
                        playlist.userAgent
                    )
                    // Sin toast: "Lista actualizada" lo enseña la banda global (check verde, ver
                    // SyncNoticeCenter), también si ya se salió de esta pantalla.
                    editorViewModel.acknowledgeRefreshResult()
                }
            }
            PlaylistRefreshJobStore.Phase.ERROR -> {
                updateBinding.updateProgressBar.visibility = View.GONE
                updateBinding.btnUpdateNow.isEnabled = true
                Toast.makeText(
                    requireContext(),
                    R.string.playlist_update_connection_error,
                    Toast.LENGTH_SHORT
                ).show()
                editorViewModel.acknowledgeRefreshResult()
            }
            PlaylistRefreshJobStore.Phase.IDLE -> {
                if (!job.isRunning) {
                    updateBinding.updateProgressBar.visibility = View.GONE
                    updateBinding.btnUpdateNow.isEnabled = true
                }
            }
        }
    }

    private fun populateEditor(playlist: PlaylistEntity) {
        nameFieldView.setName(playlist.name)
        formView.setType(playlist.type)
        formView.populate(playlist)

        logoPriorityBinding.spLogoPriority.setSelection(
            LogoPriority.spinnerIndex(playlist.logoPriority)
        )

        val catchupIndex = CatchupType.editorSpinnerIndex(playlist.catchupType)
        catchupBinding.spCatchupType.setSelection(catchupIndex)
        catchupBinding.spCatchupDurationDays.setSelection(
            CatchupEditorOptions.durationIndexFor(playlist.catchupDurationDays)
        )
        val offsetSeconds = playlist.catchupOffsetSeconds.coerceAtLeast(0)
        catchupBinding.spCatchupOffsetHours.setSelection(
            (offsetSeconds / 3600).coerceIn(0, CatchupEditorOptions.MAX_OFFSET_HOURS)
        )
        catchupBinding.spCatchupOffsetMinutes.setSelection(
            ((offsetSeconds % 3600) / 60).coerceIn(0, CatchupEditorOptions.MAX_OFFSET_MINUTES)
        )
        catchupBinding.spCatchupOffsetSeconds.setSelection(
            (offsetSeconds % 60).coerceIn(0, CatchupEditorOptions.MAX_OFFSET_SECONDS)
        )

        userAgentBinding.etUserAgent.setText(playlist.userAgent.orEmpty())

        suppressUpdatePersist = true
        updateBinding.spUpdateInterval.setSelection(
            UpdateIntervalOptions.indexOf(playlist.updateIntervalHours)
        )
        updateBinding.root.post { suppressUpdatePersist = false }

        binding.sectionConnection.setTitle(
            if (playlist.type == PlaylistType.XTREAM) {
                getString(R.string.editor_connection_xtream)
            } else {
                getString(R.string.editor_connection_m3u)
            }
        )
        refreshSectionSummaries()
        refreshEpgSummary(
            editorViewModel.epgSources.value.size,
            editorViewModel.epgSources.value.count { it.enabled }
        )
    }

    private fun ensureCategoriesBound() {
        if (categoriesBound) return
        val selection = pendingCategorySelection ?: existingPlaylist?.selectedCategories ?: return
        bindCategories(selection)
    }

    private fun selectedCategoryCount(): Int {
        if (categoriesBound) return categoryView.getSelectedCount()
        val raw = pendingCategorySelection ?: existingPlaylist?.selectedCategories ?: return 0
        val stored = SelectedCategoriesCodec.decode(raw)
        return stored.selection.live.size +
            stored.selection.vod.size +
            stored.selection.series.size
    }

    /**
     * Pinta una única vez, con las categorías reales de Room (`categories`, consulta indexada y
     * rápida) — nunca con el snapshot `catalog` guardado dentro de `selectedCategories` en un
     * pintado "optimista" previo: ese snapshot puede quedar incompleto, y reconstruir la lista a
     * partir de solo las categorías *seleccionadas* (fallback de `orFromSelection`) hacía
     * desaparecer por completo cualquier categoría deseleccionada, sin forma de volver a
     * marcarla. `categoriesBound` sigue en `false` mientras se carga: el resumen del acordeón ya
     * tiene su propio fallback (`selectedCategoryCount()` decodifica `pendingCategorySelection`),
     * así que no hace falta un segundo mecanismo de conteo provisional en la vista.
     */
    private fun bindCategories(rawSelection: String) {
        categoryBindJob?.cancel()
        val stored = SelectedCategoriesCodec.decode(rawSelection)
        categoriesBound = false
        categoryBindJob = viewLifecycleOwner.lifecycleScope.launch {
            val fresh = withContext(Dispatchers.IO) { loadFreshCategoryGroups() }
            if (!isAdded) return@launch
            if (fresh != null) {
                categoryView.bind(fresh, stored)
                categoriesBound = true
            } else if (requireAppContainer().playlistRepository.isPlaylistCacheInaccessible(playlistId)) {
                Toast.makeText(
                    requireContext(),
                    R.string.playlist_access_error,
                    Toast.LENGTH_LONG
                ).show()
            }
            refreshSectionSummaries()
        }
        refreshSectionSummaries()
    }

    private fun currentStoredCategorySelection(): StoredCategorySelection {
        val saved = SelectedCategoriesCodec.decode(
            existingPlaylist?.selectedCategories ?: return StoredCategorySelection(SelectedCategories())
        )
        if (!categoriesBound) return saved
        return categoryView.getStoredSelection()
    }

    private suspend fun loadFreshCategoryGroups(): CategoryGroups? {
        return requireAppContainer().playlistRepository.loadCategoryGroups(playlistId)
    }

    /** Fila informativa al final del editor ("X canales · Y películas · Z series"): mismos
     *  contadores de [com.trama.trama.data.repository.PlaylistRepository.loadContentDiagnostics]. */
    private fun loadContentDiagnostics() {
        viewLifecycleOwner.lifecycleScope.launch {
            val diagnostics = withContext(Dispatchers.IO) {
                requireAppContainer().playlistRepository.loadContentDiagnostics(playlistId)
            }
            if (!isAdded) return@launch
            binding.tvContentDiagnostics.text = PlaylistDiagnosticsFormatter.format(requireContext(), diagnostics)
            binding.rowContentDiagnostics.visibility = View.VISIBLE
        }
    }

    private fun settingsOverlayManager(): FragmentManager? {
        return (parentFragment as? SettingsFragment)?.childFragmentManager
    }

    private fun openEpgSourceEditor(sourceId: Long) {
        val fm = settingsOverlayManager() ?: return
        fm.beginTransaction()
            .replace(R.id.overlayContainer, EpgSourceEditorFragment.newInstance(playlistId, sourceId))
            .addToBackStack(EPG_EDITOR_BACK_STACK)
            .commit()
    }

    private fun confirmDeleteEpgSource(source: EpgSourceEntity) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.editor_epg_delete_title)
            .setMessage(R.string.editor_epg_delete_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.wizard_delete) { _, _ ->
                val container = requireAppContainer()
                viewLifecycleOwner.lifecycleScope.launch {
                    container.tvEpgService.invalidateSource(source.id, source.playlistId)
                    editorViewModel.deleteEpgSource(
                        source = source,
                        onComplete = {
                            if (isAdded) {
                                Toast.makeText(
                                    requireContext(),
                                    R.string.wizard_deleted,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onError = {
                            if (isAdded) {
                                Toast.makeText(
                                    requireContext(),
                                    R.string.wizard_generic_error,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
            }
            .show()
    }

    private fun scheduleAutoPersist() {
        if (suppressAutoPersist || !hasPopulatedEditor) return
        autoPersistJob?.cancel()
        autoPersistJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(AUTO_PERSIST_DEBOUNCE_MS)
            executeAutoPersist()
        }
    }

    private fun scheduleCategoryPersist() {
        if (suppressAutoPersist || !hasPopulatedEditor || !categoriesBound) return
        categoryPersistJob?.cancel()
        categoryPersistJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(CATEGORY_PERSIST_DEBOUNCE_MS)
            persistCategorySelectionOnly()
        }
    }

    private fun persistCategorySelectionOnly() {
        val existing = existingPlaylist ?: return
        if (!categoriesBound) return

        val stored = categoryView.getStoredSelection()
        val encoded = SelectedCategoriesCodec.encode(stored)
        if (existing.selectedCategories == encoded) return

        viewLifecycleOwner.lifecycleScope.launch {
            val updated = existing.copy(selectedCategories = encoded)
            try {
                withContext(Dispatchers.IO) {
                    requireAppContainer().playlistRepository.updatePlaylist(updated)
                }
            } catch (_: Exception) {
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.wizard_generic_error, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            if (!isAdded) return@launch
            existingPlaylist = updated
            pendingCategorySelection = encoded
            editorViewModel.reloadPlaylist()
            requireAppContainer().playlistCatalogInvalidator.invalidateAll()
        }
    }

    /** [nameFieldView.validate] ya pinta su propio banner de error (vacío o duplicado) -- excluye
     * la propia lista para no autobloquearse contra su nombre sin cambios. */
    private suspend fun validatePlaylistName(): Boolean = nameFieldView.validate { name ->
        requireAppContainer().playlistRepository.isNameTaken(name, excludeId = playlistId)
    }

    private suspend fun executeAutoPersist(
        refreshCatalog: Boolean? = null
    ) {
        val existing = existingPlaylist ?: return
        if (!validatePlaylistName()) return
        if (!formView.validate()) return

        viewLifecycleOwner.lifecycleScope.launch {
            if (formView.getType() == PlaylistType.M3U && hasM3uUrlChanged()) {
                if (!formView.validateIncludingM3uHeader()) return@launch
            }

            val draft = buildDraftPlaylist(existing)
            val stored = currentStoredCategorySelection()
            val remoteRefresh = when (refreshCatalog) {
                true -> true
                false -> false
                null -> needsRemoteRefresh(existing, draft)
            }

            editorViewModel.persistPlaylist(
                playlist = draft,
                stored = stored,
                clearContentCache = remoteRefresh,
                onSuccess = { saved ->
                    existingPlaylist = saved
                    pendingCategorySelection = saved.selectedCategories
                    if (remoteRefresh) {
                        editorViewModel.startRefresh(saved)
                    } else {
                        requireAppContainer().playlistCatalogInvalidator.invalidateAll()
                    }
                },
                onError = {
                    Toast.makeText(requireContext(), R.string.wizard_generic_error, Toast.LENGTH_SHORT).show()
                }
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

    private fun hasM3uUrlChanged(): Boolean {
        val existing = existingPlaylist ?: return true
        if (existing.type != PlaylistType.M3U) return true
        val current = formView.getPlaylist(nameFieldView.getName(), playlistId).m3uUrl?.trim().orEmpty()
        return current != existing.m3uUrl?.trim().orEmpty()
    }

    private fun buildDraftPlaylist(existing: PlaylistEntity): PlaylistEntity {
        val basePlaylist = formView.getPlaylist(
            name = nameFieldView.getName(),
            existingId = playlistId
        )
        return basePlaylist.copy(
            createdAt = existing.createdAt,
            position = existing.position,
            enabled = existing.enabled,
            logoPriority = LogoPriority.fromSpinnerIndex(
                logoPriorityBinding.spLogoPriority.selectedItemPosition
            ),
            catchupType = CatchupType.fromEditorSpinnerIndex(catchupBinding.spCatchupType.selectedItemPosition),
            catchupDurationDays = CatchupEditorOptions.durationDaysAt(
                catchupBinding.spCatchupDurationDays.selectedItemPosition
            ),
            catchupOffsetSeconds = readCatchupOffsetSeconds(),
            userAgent = userAgentBinding.etUserAgent.text.toString().trim().ifBlank { null },
            autoUpdate = false,
            updateIntervalHours = UpdateIntervalOptions.hoursAt(
                updateBinding.spUpdateInterval.selectedItemPosition
            ),
            selectedCategories = SelectedCategoriesCodec.encode(currentStoredCategorySelection()),
            lastUpdate = existing.lastUpdate,
            epgUrl = null
        )
    }

    fun tryNavigateBack(): Boolean {
        // autoPersistJob/categoryPersistJob viven en viewLifecycleOwner.lifecycleScope: si el
        // usuario edita un campo y sale inmediatamente (antes del debounce), esa corrutina se
        // cancela sin llegar a guardar. Cancelamos el debounce y forzamos un guardado awaited
        // aquí para no perder el cambio.
        autoPersistJob?.cancel()
        categoryPersistJob?.cancel()
        viewLifecycleOwner.lifecycleScope.launch {
            flushPendingEdits()
            if (isAdded) navigateBackForced()
        }
        return true
    }

    private suspend fun flushPendingEdits() {
        val existing = existingPlaylist ?: return
        if (!hasPopulatedEditor) return
        if (!validatePlaylistName() || !formView.validate()) return
        val draft = buildDraftPlaylist(existing)
        withContext(Dispatchers.IO) {
            requireAppContainer().playlistRepository.updatePlaylist(draft)
        }
        if (isAdded) {
            requireAppContainer().playlistCatalogInvalidator.invalidateAll()
        }
    }

    private fun setDeletingState(deleting: Boolean) {
        binding.tvDelete.isEnabled = !deleting
        binding.tvDelete.alpha = if (deleting) 0.5f else 1f
        binding.tvDelete.setText(
            if (deleting) R.string.wizard_deleting_message else R.string.wizard_delete
        )
    }

    private fun confirmDeletePlaylist() {
        val playlist = existingPlaylist ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.wizard_delete_title)
            .setMessage(R.string.wizard_delete_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.wizard_delete) { _, _ ->
                // playlistViewModel.deletePlaylist() es fire-and-forget sobre un viewModelScope
                // ligado a este fragment: navegar atrás justo después lo cancelaba a mitad de
                // borrado en Room. Esperamos aquí a que el borrado real termine antes de navegar.
                viewLifecycleOwner.lifecycleScope.launch {
                    setDeletingState(true)
                    val container = requireAppContainer()
                    withContext(Dispatchers.IO) {
                        container.playlistRefreshJobStore.cancelRefresh(playlist.id)
                        container.playlistRepository.deletePlaylist(playlist)
                    }
                    if (!isAdded) return@launch
                    container.playlistCatalogInvalidator.invalidateAll()
                    Toast.makeText(requireContext(), R.string.wizard_deleted, Toast.LENGTH_SHORT).show()
                    navigateBackForced()
                }
            }
            .show()
    }

    private fun triggerManualUpdate() {
        if (!formView.validate()) return
        // Sin toast: el aviso "Actualizando…" ya lo da la banda de sincronización (SyncBannerView).
        viewLifecycleOwner.lifecycleScope.launch { executeAutoPersist(refreshCatalog = true) }
    }

    private fun navigateBackForced() {
        val overlayFm = settingsOverlayManager()
        if (overlayFm != null) {
            overlayFm.popBackStack()
            return
        }
        // Host inesperado (p. ej. restauración tras rotación / nesting raro): no crashear.
        if (parentFragmentManager.backStackEntryCount > 0) {
            parentFragmentManager.popBackStack()
        } else {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
    }

    private fun readCatchupOffsetSeconds(): Int {
        val hours = CatchupEditorOptions.hoursAt(catchupBinding.spCatchupOffsetHours.selectedItemPosition)
        val minutes = CatchupEditorOptions.minutesAt(catchupBinding.spCatchupOffsetMinutes.selectedItemPosition)
        val seconds = CatchupEditorOptions.secondsAt(catchupBinding.spCatchupOffsetSeconds.selectedItemPosition)
        return hours * 3600 + minutes * 60 + seconds
    }
}

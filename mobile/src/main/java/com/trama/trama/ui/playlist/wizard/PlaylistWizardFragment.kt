package com.trama.trama.ui.playlist.wizard

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.MainActivity
import com.trama.trama.R
import com.trama.trama.core.util.SerializationCompat.getSerializableCompat
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.databinding.FragmentPlaylistWizardBinding
import com.trama.trama.core.util.AppLocale
import com.trama.trama.ui.common.AppData
import com.trama.trama.ui.common.AppLocaleRestartDialog
import com.trama.trama.ui.common.BackupImportController
import com.trama.trama.ui.common.RegionPreferencesBinder
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.components.CategorySelectionView
import com.trama.trama.ui.components.PlaylistFormView
import com.trama.trama.ui.components.PlaylistNameFieldView
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.launch

class PlaylistWizardFragment : Fragment(R.layout.fragment_playlist_wizard) {

    private enum class Provider { XTREAM, M3U }

    private var _binding: FragmentPlaylistWizardBinding? = null
    private val binding get() = _binding!!

    private var selectedProvider = Provider.XTREAM
    private var isFirstLaunch = false
    private var isEmbedded = false
    private var currentStepView: View? = null
    private var hasPlayedEntryAnimation = false
    private var isDeletingPlaylist = false

    private lateinit var viewModel: PlaylistWizardViewModel

    private lateinit var loginContainer: View
    private lateinit var stepIndicator: View
    private lateinit var dotStep1: View
    private lateinit var dotStep2: View
    private lateinit var dotStep3: View
    private lateinit var dotStep4: View

    private lateinit var btnBack: ImageButton
    private lateinit var btnDelete: ImageButton
    private lateinit var tvToolbarTitle: TextView
    private lateinit var btnContinue: Button
    private lateinit var savingIndicatorRow: View
    private lateinit var tvSavingMessage: TextView

    private lateinit var stepPlaylistData: View
    private lateinit var stepConnection: View
    private lateinit var stepAnalysis: View
    private lateinit var stepCategories: View
    private lateinit var stepRegion: View

    private lateinit var playlistNameFieldView: PlaylistNameFieldView
    private lateinit var playlistFormView: PlaylistFormView
    private lateinit var categorySelectionView: CategorySelectionView

    private lateinit var spLanguage: Spinner
    private lateinit var spCountry: Spinner
    private lateinit var regionBinder: RegionPreferencesBinder

    private lateinit var tvAnalysisStatus: TextView
    private lateinit var tvAnalysisProgress: TextView
    private lateinit var progressAnalysis: ProgressBar

    private lateinit var btnXtream: Button
    /** Primer paso solo móvil (null en el layout de TV). */
    private var stepStartChoice: View? = null
    private var startChoiceVisible = false
    /** La pantalla «¿Cómo quieres empezar?» se ofreció en esta sesión: ATRÁS desde el primer paso vuelve a ella. */
    private var startChoiceOffered = false
    /** Solo TV: aún se comprueba si ya hay listas; mientras tanto no se pinta ningún paso (sin parpadeo). */
    private var startChoicePending = false
    private val backupImport = BackupImportController(this)
    private lateinit var btnM3U: Button
    private lateinit var m3uNoticeBanner: View

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentPlaylistWizardBinding.bind(view)

        isFirstLaunch = arguments?.getBoolean(ARG_FIRST_LAUNCH, false) == true
        isEmbedded = arguments?.getBoolean(ARG_EMBEDDED, false) == true

        initViewModel()
        bindWizardViews()
        setupWindowInsets()
        initListeners()
        initFromArguments()
    }

    private fun initViewModel() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.playlistWizardViewModelFactory()
        )[PlaylistWizardViewModel::class.java]
    }

    private fun bindWizardViews() {
        val content = binding.wizardContent
        loginContainer = content.root
        stepIndicator = content.stepIndicator
        dotStep1 = content.dotStep1
        dotStep2 = content.dotStep2
        dotStep3 = content.dotStep3
        dotStep4 = content.dotStep4
        btnContinue = content.btnContinue
        savingIndicatorRow = content.savingIndicatorRow
        tvSavingMessage = content.tvSavingMessage

        stepPlaylistData = content.stepPlaylistData
        stepConnection = content.stepConnection
        stepAnalysis = content.stepAnalysis
        stepCategories = content.stepCategories
        stepRegion = content.stepRegion

        playlistNameFieldView = content.playlistNameFieldView
        playlistFormView = content.playlistFormView
        categorySelectionView = content.categorySelectionView

        spLanguage = content.spLanguage
        spCountry = content.spCountry

        tvAnalysisStatus = content.tvAnalysisStatus
        tvAnalysisProgress = content.tvAnalysisProgress
        progressAnalysis = content.progressAnalysis

        btnXtream = content.btnXtream
        stepStartChoice = content.stepStartChoice
        btnM3U = content.btnM3u
        m3uNoticeBanner = content.m3uNoticeBanner

        btnBack = binding.btnBack
        btnDelete = binding.btnDelete
        tvToolbarTitle = binding.tvToolbarTitle
    }

    private fun setupWindowInsets() {
        if (isEmbedded) return

        ViewCompat.setOnApplyWindowInsetsListener(binding.wizardRoot) { root, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.updatePadding(top = systemBars.top, bottom = systemBars.bottom)
            insets
        }
    }

    private fun initListeners() {
        btnContinue.setOnClickListener { onContinueClicked() }
        btnBack.setOnClickListener { onBackNavigation() }
        btnDelete.setOnClickListener { confirmDelete() }

        binding.wizardContent.btnStartAddNew?.setOnClickListener { onStartAddNewData() }
        binding.wizardContent.btnStartImportBackup?.setOnClickListener { backupImport.start() }

        btnXtream.setOnClickListener {
            selectedProvider = Provider.XTREAM
            updateProviderChips()
        }
        btnM3U.setOnClickListener {
            selectedProvider = Provider.M3U
            updateProviderChips()
        }

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if ((activity as? PlaylistWizardActivity)?.isTermsAcceptancePending() == true) return
                    onBackNavigation()
                }
            }
        )

        viewModel.currentStep.observe(viewLifecycleOwner) { step ->
            step?.let { renderStep(it, animate = hasPlayedEntryAnimation) }
        }

        viewModel.analysisState.observe(viewLifecycleOwner) { state ->
            when (state) {
                is PlaylistWizardViewModel.AnalysisUiState.Running ->
                    updateAnalysisProgress(state.progress, state.message)
                is PlaylistWizardViewModel.AnalysisUiState.Success ->
                    bindCategories(state)
                is PlaylistWizardViewModel.AnalysisUiState.Error ->
                    showErrorDialog(state.message)
                else -> Unit
            }
        }

        viewModel.saveState.observe(viewLifecycleOwner) { state ->
            when (state) {
                is PlaylistWizardViewModel.SaveUiState.Success -> onSaveSuccess()
                is PlaylistWizardViewModel.SaveUiState.Deleted -> onDeleteSuccess()
                is PlaylistWizardViewModel.SaveUiState.Error ->
                    showErrorDialog(state.message)
                is PlaylistWizardViewModel.SaveUiState.Saving ->
                    setSaving(true)
                else -> setSaving(false)
            }
        }

        viewModel.loadState.observe(viewLifecycleOwner) { state ->
            when (state) {
                is PlaylistWizardViewModel.LoadUiState.Success ->
                    populateFromPlaylist(state.playlist, state.m3uEpgUrl)
                is PlaylistWizardViewModel.LoadUiState.Error ->
                    showErrorDialog(state.message) { exitWizard() }
                else -> Unit
            }
        }
    }

    private fun initFromArguments() {
        updateToolbar()

        val playlistId = arguments?.getLong(ARG_PLAYLIST_ID, 0L)?.takeIf { it != 0L }
        val presetType = arguments?.getSerializableCompat(ARG_PLAYLIST_TYPE, PlaylistType::class.java)

        if (playlistId != null) {
            viewModel.loadPlaylist(playlistId)
        } else if (presetType != null) {
            selectedProvider = if (presetType == PlaylistType.XTREAM) {
                Provider.XTREAM
            } else {
                Provider.M3U
            }
            updateProviderChips()
        }

        val offerStartChoice = shouldShowStartChoice(playlistId, presetType)
        // Móvil y TV: solo si todavía NO hay datos (primer arranque). Con listas ya creadas, añadir una
        // lista sigue siendo el asistente de siempre.
        startChoicePending = offerStartChoice
        if (offerStartChoice) resolveStartChoice()
        renderStep(PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA, animate = false)
        setupRegionSpinners()
        setupPresentation()
    }

    private fun setupPresentation() {
        when {
            isEmbedded -> {
                binding.toolbar.visibility = View.GONE
                stepIndicator.visibility = View.VISIBLE
                dotStep4.visibility = View.GONE
                loginContainer.alpha = 1f
                binding.wizardRoot.layoutParams = binding.wizardRoot.layoutParams.apply {
                    height = LinearLayout.LayoutParams.MATCH_PARENT
                }
                (binding.wizardContent.root.layoutParams as LinearLayout.LayoutParams).apply {
                    height = LinearLayout.LayoutParams.MATCH_PARENT
                    weight = 1f
                }
                (loginContainer.layoutParams as LinearLayout.LayoutParams).apply {
                    height = LinearLayout.LayoutParams.MATCH_PARENT
                }
                binding.wizardContent.root.setPadding(
                    resources.getDimensionPixelSize(R.dimen.wizard_embedded_horizontal_padding),
                    0,
                    resources.getDimensionPixelSize(R.dimen.wizard_embedded_horizontal_padding),
                    0
                )
            }
            isFirstLaunch -> {
                binding.toolbar.visibility = View.GONE
                stepIndicator.visibility = View.VISIBLE
                dotStep4.visibility = View.VISIBLE
                binding.wizardRoot.gravity = Gravity.CENTER_VERTICAL
                (binding.wizardContent.root.layoutParams as LinearLayout.LayoutParams).apply {
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    weight = 0f
                }
                loginContainer.alpha = 0f
                loginContainer.post {
                    WizardStepAnimator.animateContainerEntry(loginContainer) {
                        (activity as? FirstLaunchPresentationHost)
                            ?.onFirstLaunchEntryAnimationFinished()
                    }
                    hasPlayedEntryAnimation = true
                }
            }
            else -> {
                binding.toolbar.visibility = View.VISIBLE
                stepIndicator.visibility = View.GONE
                loginContainer.alpha = 1f
            }
        }
    }

    private fun setupRegionSpinners() {
        val container = requireAppContainer()
        regionBinder = RegionPreferencesBinder(
            languageSpinner = spLanguage,
            countrySpinner = spCountry,
            scope = viewLifecycleOwner.lifecycleScope,
            loadConfig = { container.configRepository.currentConfig() },
            onRegionChanged = { languageCode, countryCode ->
                container.configRepository.setRegion(languageCode, countryCode)
            },
            onLanguageChanged = { languageCode ->
                if (!isFirstLaunch) {
                    AppLocaleRestartDialog.show(requireActivity(), languageCode)
                }
            },
            onLanguageChangeReverted = {
                AppLocaleRestartDialog.dismiss()
            }
        )
        regionBinder.setup(requireContext(), SpinnerHelper.Theme.DARK)
    }

    private fun updateToolbar() {
        if (isEmbedded) {
            binding.toolbar.visibility = View.GONE
            return
        }

        if (isFirstLaunch && !viewModel.isEditMode) {
            binding.toolbar.visibility = View.GONE
            return
        }

        binding.toolbar.visibility = View.VISIBLE
        btnBack.visibility = View.VISIBLE
        btnDelete.visibility = if (viewModel.isEditMode) View.VISIBLE else View.GONE
        tvToolbarTitle.text = when {
            viewModel.isEditMode -> getString(R.string.wizard_edit_title)
            else -> getString(R.string.wizard_add_title)
        }
    }

    private fun populateFromPlaylist(
        playlist: com.trama.trama.data.local.entities.PlaylistEntity,
        m3uEpgUrl: String? = null
    ) {
        playlistNameFieldView.setName(playlist.name)
        selectedProvider = if (playlist.type == PlaylistType.XTREAM) {
            Provider.XTREAM
        } else {
            Provider.M3U
        }
        updateProviderChips()
        playlistFormView.populate(playlist)
        playlistFormView.setEpgUrl(m3uEpgUrl)
        updateToolbar()
    }

    private fun renderStep(step: PlaylistWizardViewModel.WizardStep, animate: Boolean) {
        if (startChoicePending) {
            hideAllSteps()
            return
        }
        if (startChoiceVisible) {
            showStartChoice()
            return
        }
        val nextStepView = viewForStep(step)

        if (animate && currentStepView != null && currentStepView !== nextStepView) {
            WizardStepAnimator.transitionSteps(currentStepView, nextStepView)
        } else {
            hideAllSteps()
            nextStepView.visibility = View.VISIBLE
            nextStepView.alpha = 1f
            nextStepView.translationY = 0f
        }
        currentStepView = nextStepView

        updateStepIndicator(step)

        if (step == PlaylistWizardViewModel.WizardStep.CONNECTION) {
            playlistFormView.setType(currentPlaylistType())
        }

        val isAnalyzing = step == PlaylistWizardViewModel.WizardStep.ANALYSIS
        setContinueEnabled(!isAnalyzing)

        btnContinue.text = when (step) {
            PlaylistWizardViewModel.WizardStep.CATEGORIES ->
                if (isFirstLaunch) getString(R.string.continueStep)
                else getString(R.string.wizard_finish)
            PlaylistWizardViewModel.WizardStep.REGION ->
                getString(R.string.wizard_finish)
            else -> getString(R.string.continueStep)
        }

        placeTvFocus(step, nextStepView, animated = animate)
    }

    /** Solo móvil, lista NUEVA sin tipo preseleccionado y aún sin elegir: se ofrece el primer paso. */
    private fun shouldShowStartChoice(playlistId: Long?, presetType: PlaylistType?): Boolean =
        stepStartChoice != null && playlistId == null && presetType == null &&
            !viewModel.isEditMode && !viewModel.startChoiceDone

    /** La elección «datos nuevos / backup» solo se ofrece si no hay ninguna lista creada. */
    private fun resolveStartChoice() {
        viewLifecycleOwner.lifecycleScope.launch {
            val hasData = runCatching { requireAppContainer().playlistRepository.count() > 0 }
                .getOrDefault(true)
            if (_binding == null) return@launch
            startChoicePending = false
            startChoiceVisible = !hasData
            if (startChoiceVisible) startChoiceOffered = true
            viewModel.startChoiceDone = hasData
            // setSaving() pudo ocultar «Siguiente» mientras se comprobaba si había datos: se restaura.
            if (!startChoiceVisible) btnContinue.visibility = View.VISIBLE
            renderStep(viewModel.currentStep.value ?: PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA, animate = false)
        }
    }

    private fun showStartChoice() {
        hideAllSteps()
        stepStartChoice?.visibility = View.VISIBLE
        btnContinue.visibility = View.GONE
        currentStepView = stepStartChoice
        if (AppLocale.isTelevision(requireContext())) {
            stepStartChoice?.post { if (_binding != null && startChoiceVisible) binding.wizardContent.btnStartAddNew.requestFocus() }
        }
    }

    private fun onStartAddNewData() {
        viewModel.startChoiceDone = true
        startChoiceVisible = false
        stepStartChoice?.visibility = View.GONE
        btnContinue.visibility = View.VISIBLE
        currentStepView = null
        renderStep(viewModel.currentStep.value ?: PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA, animate = false)
    }

    private fun hideAllSteps() {
        stepStartChoice?.visibility = View.GONE
        stepPlaylistData.visibility = View.GONE
        stepConnection.visibility = View.GONE
        stepAnalysis.visibility = View.GONE
        stepCategories.visibility = View.GONE
        stepRegion.visibility = View.GONE
    }

    private fun viewForStep(step: PlaylistWizardViewModel.WizardStep): View {
        return when (step) {
            PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA -> stepPlaylistData
            PlaylistWizardViewModel.WizardStep.CONNECTION -> stepConnection
            PlaylistWizardViewModel.WizardStep.ANALYSIS -> stepAnalysis
            PlaylistWizardViewModel.WizardStep.CATEGORIES -> stepCategories
            PlaylistWizardViewModel.WizardStep.REGION -> stepRegion
        }
    }

    private fun updateStepIndicator(step: PlaylistWizardViewModel.WizardStep) {
        if (!isFirstLaunch && !isEmbedded) return

        val active = R.drawable.bg_wizard_dot_active
        val inactive = R.drawable.bg_wizard_dot_inactive

        dotStep1.setBackgroundResource(
            if (step == PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA) active else inactive
        )
        dotStep2.setBackgroundResource(
            if (step == PlaylistWizardViewModel.WizardStep.CONNECTION ||
                step == PlaylistWizardViewModel.WizardStep.ANALYSIS
            ) active else inactive
        )
        dotStep3.setBackgroundResource(
            if (step == PlaylistWizardViewModel.WizardStep.CATEGORIES) active else inactive
        )
        if (isFirstLaunch) {
            dotStep4.setBackgroundResource(
                if (step == PlaylistWizardViewModel.WizardStep.REGION) active else inactive
            )
        }

        // Solo existe en el layout de Android TV (layout-television): "Paso 2 de 3".
        binding.wizardContent.tvWizardStepCounter?.let { counter ->
            val number = when (step) {
                PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA -> 1
                PlaylistWizardViewModel.WizardStep.CONNECTION,
                PlaylistWizardViewModel.WizardStep.ANALYSIS -> 2
                PlaylistWizardViewModel.WizardStep.CATEGORIES -> 3
                PlaylistWizardViewModel.WizardStep.REGION -> 4
            }
            counter.text = getString(R.string.tv_wizard_step_counter, number, if (isFirstLaunch) 4 else 3)
            counter.visibility = View.VISIBLE
        }
    }

    /**
     * Solo Android TV: al cambiar de paso el foco del mando se coloca donde toca. Sin esto se quedaba
     * en el botón del paso anterior (o en ningún sitio, si el paso que lo tenía desaparecía).
     * En Categorías va directo a Continuar/Finalizar: los grupos entran plegados ([TvCategoryAccordion])
     * y lo habitual es aceptar la selección tal cual; quien quiera cambiarla sube a los grupos.
     */
    private fun placeTvFocus(step: PlaylistWizardViewModel.WizardStep, stepView: View, animated: Boolean) {
        if (!AppLocale.isTelevision(requireContext())) return
        if (step == PlaylistWizardViewModel.WizardStep.ANALYSIS) return
        stepView.postDelayed({
            if (_binding == null || currentStepView !== stepView) return@postDelayed
            val target = if (step == PlaylistWizardViewModel.WizardStep.CATEGORIES) {
                btnContinue
            } else {
                stepView.findFirstFocusable() ?: btnContinue
            }
            target.requestFocus()
        }, if (animated) TV_FOCUS_AFTER_TRANSITION_MS else 0L)
    }

    private fun View.findFirstFocusable(): View? =
        getFocusables(View.FOCUS_DOWN).firstOrNull { it !== this && it.isShown }

    private fun onContinueClicked() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                when (viewModel.currentStep.value) {
                    PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA -> goToConnectionStep()
                    PlaylistWizardViewModel.WizardStep.CONNECTION -> startAnalysis()
                    PlaylistWizardViewModel.WizardStep.CATEGORIES -> onCategoriesContinue()
                    PlaylistWizardViewModel.WizardStep.REGION -> savePlaylist()
                    else -> Unit
                }
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error en navegación del asistente", e)
                showErrorDialog(getString(R.string.wizard_generic_error))
            }
        }
    }

    /** [PlaylistNameFieldView.validate] ya pinta su propio banner de error (vacío o duplicado) --
     * excluye la propia lista al editar para no autobloquearse contra su nombre sin cambios. */
    private suspend fun validatePlaylistName(): Boolean {
        val valid = playlistNameFieldView.validate { name ->
            requireAppContainer().playlistRepository.isNameTaken(name, excludeId = viewModel.nameCheckExcludeId)
        }
        // El banner de error vive en el paso "Datos de la lista": si el fallo ocurre en un paso
        // posterior (categorías/guardado final), sin esto el asistente se quedaba bloqueado sin
        // ningún indicio visible de por qué.
        if (!valid && viewModel.currentStep.value != PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA) {
            viewModel.goToStep(PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA)
        }
        return valid
    }

    private suspend fun goToConnectionStep() {
        if (!validatePlaylistName()) return
        viewModel.goToStep(PlaylistWizardViewModel.WizardStep.CONNECTION)
    }

    private fun startAnalysis() {
        if (playlistFormView.getType() == PlaylistType.M3U) {
            btnContinue.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    if (!playlistFormView.validateIncludingM3uHeader()) return@launch
                    proceedWithAnalysis()
                } finally {
                    btnContinue.isEnabled = true
                }
            }
            return
        }

        if (!playlistFormView.validate()) return
        proceedWithAnalysis()
    }

    private fun proceedWithAnalysis() {
        resetAnalysisUi()
        val playlist = buildDraftPlaylist()
        viewModel.startAnalysis(playlist, playlistFormView.getM3uEpgUrl())
    }

    private fun bindCategories(state: PlaylistWizardViewModel.AnalysisUiState.Success) {
        categorySelectionView.bind(state.categoryGroups, state.selection)
    }

    private suspend fun onCategoriesContinue() {
        if (!validatePlaylistName()) return
        if (isFirstLaunch) {
            viewModel.goToStep(PlaylistWizardViewModel.WizardStep.REGION)
        } else {
            savePlaylist()
        }
    }

    private suspend fun savePlaylist() {
        if (!validatePlaylistName()) return

        isDeletingPlaylist = false
        val selection = categorySelectionView.getSelection()
        val catalog = viewModel.categoryGroups ?: return
        val playlist = buildDraftPlaylist()
        viewModel.savePlaylist(playlist, selection, catalog)
    }

    private fun buildDraftPlaylist(): com.trama.trama.data.local.entities.PlaylistEntity {
        val name = playlistNameFieldView.getName()
        val draft = playlistFormView.getPlaylist(name, viewModel.playlistId)
        val existing = viewModel.existingPlaylist
        return if (existing != null) {
            draft.copy(
                id = existing.id,
                createdAt = existing.createdAt,
                position = existing.position,
                enabled = existing.enabled,
                selectedCategories = existing.selectedCategories,
                autoUpdate = existing.autoUpdate,
                updateIntervalHours = existing.updateIntervalHours,
                logoPriority = existing.logoPriority,
                catchupType = existing.catchupType,
                userAgent = existing.userAgent,
                lastUpdate = existing.lastUpdate
            )
        } else {
            draft
        }
    }

    private fun onSaveSuccess() {
        Toast.makeText(requireContext(), R.string.wizard_saved, Toast.LENGTH_SHORT).show()
        viewModel.resetSaveState()
        if (isFirstLaunch) {
            saveRegionAndGoToMain()
        } else {
            exitWizard()
        }
    }

    private fun saveRegionAndGoToMain() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val configRepository = requireAppContainer().configRepository
                val languageCode = AppData.languageCodeAt(spLanguage.selectedItemPosition)
                val countryCode = AppData.countryCodeAt(spCountry.selectedItemPosition)
                configRepository.setRegion(languageCode, countryCode)

                if (!AppLocale.sessionLanguageCode().equals(languageCode, ignoreCase = true)) {
                    AppLocale.restartApp(requireActivity(), languageCode)
                } else {
                    // Intent explícito por clase en los dos casos -- nada de resolución implícita
                    // vía PackageManager (getLaunchIntentForPackage, como usa
                    // AppLocale.createPlatformLaunchIntent): con MainActivity Y TvMainActivity
                    // declaradas en el mismo manifest, esa resolución podía devolver un intent que
                    // no arrancaba bien en móvil. El móvil queda así IDÉNTICO al comportamiento
                    // previo (Intent a MainActivity sin más); solo se añade la rama TV.
                    // TV: el intent de la raíz debe ser el del launcher. Al cerrarse el asistente la
                    // raíz pasa a ser la base de la tarea y Android adopta SU intent como el de la
                    // tarea; con uno sin acción, volver después desde el launcher con el reproductor
                    // abierto apilaba otra TvMainActivity (ver RootActivityLaunch).
                    val launchIntent = if (AppLocale.isTelevision(requireContext())) {
                        com.trama.trama.ui.launch.RootActivityLaunch.intent(requireContext())
                    } else {
                        Intent(requireContext(), MainActivity::class.java)
                    }
                    startActivity(launchIntent)
                    requireActivity().finish()
                }
            } catch (e: Exception) {
                TramaLog.e(TAG, "Error al guardar configuración regional", e)
                showErrorDialog(getString(R.string.wizard_region_save_error))
            }
        }
    }

    private fun onDeleteSuccess() {
        Toast.makeText(requireContext(), R.string.wizard_deleted, Toast.LENGTH_SHORT).show()
        viewModel.resetSaveState()
        exitWizard()
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.wizard_delete_title)
            .setMessage(R.string.wizard_delete_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.wizard_delete) { _, _ ->
                isDeletingPlaylist = true
                viewModel.deletePlaylist()
            }
            .show()
    }

    private fun onBackNavigation() {
        val allowRegionStep = !isEmbedded && isFirstLaunch
        if (viewModel.goToPreviousStep(allowRegionStep)) return
        if (startChoiceOffered && !startChoiceVisible) {
            // Primer paso tras «Añadir nuevos datos»: ATRÁS vuelve a la elección inicial.
            viewModel.startChoiceDone = false
            startChoiceVisible = true
            renderStep(viewModel.currentStep.value ?: PlaylistWizardViewModel.WizardStep.PLAYLIST_DATA, animate = false)
            return
        }
        exitWizard()
    }

    private fun exitWizard() {
        if (isEmbedded) {
            val hostManager = parentFragment?.childFragmentManager
            if (hostManager != null && hostManager.backStackEntryCount > 0) {
                hostManager.popBackStack()
            } else {
                parentFragmentManager.popBackStack()
            }
        } else {
            requireActivity().finish()
        }
    }

    private fun resetAnalysisUi() {
        progressAnalysis.progress = 0
        tvAnalysisProgress.text = "0%"
        tvAnalysisStatus.text = getString(R.string.wizard_analyzing_connecting)
    }

    private fun updateAnalysisProgress(progress: Int, message: String) {
        progressAnalysis.progress = progress
        tvAnalysisProgress.text = getString(R.string.wizard_progress_percent, progress)
        tvAnalysisStatus.text = message
    }

    private fun updateProviderChips() {
        btnXtream.setBackgroundResource(
            if (selectedProvider == Provider.XTREAM) R.drawable.bg_wizard_choice_selected
            else R.drawable.bg_wizard_choice_unselected
        )
        btnM3U.setBackgroundResource(
            if (selectedProvider == Provider.M3U) R.drawable.bg_wizard_choice_selected
            else R.drawable.bg_wizard_choice_unselected
        )
        m3uNoticeBanner.visibility = if (selectedProvider == Provider.M3U) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun currentPlaylistType(): PlaylistType {
        return if (selectedProvider == Provider.XTREAM) {
            PlaylistType.XTREAM
        } else {
            PlaylistType.M3U
        }
    }

    private fun setContinueEnabled(enabled: Boolean) {
        btnContinue.isEnabled = enabled
        btnContinue.alpha = if (enabled) 1f else 0.5f
    }

    private fun setSaving(saving: Boolean) {
        setContinueEnabled(!saving)
        btnDelete.isEnabled = !saving
        // Con el primer paso (elegir datos nuevos / backup) en pantalla no hay «Continuar».
        btnContinue.visibility = if (saving || startChoiceVisible || startChoicePending) View.GONE else View.VISIBLE
        savingIndicatorRow.visibility = if (saving) View.VISIBLE else View.GONE
        if (saving) {
            tvSavingMessage.setText(
                if (isDeletingPlaylist) R.string.wizard_deleting_message else R.string.wizard_saving_message
            )
        }
    }

    private fun showErrorDialog(message: String, onDismiss: (() -> Unit)? = null) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.wizard_error_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> onDismiss?.invoke() }
            .show()
    }

    override fun onDestroyView() {
        backupImport.dismiss()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val TAG = "PlaylistWizardFragment"
        private const val ARG_PLAYLIST_ID = "playlist_id"
        private const val ARG_PLAYLIST_TYPE = "playlist_type"
        private const val ARG_FIRST_LAUNCH = "first_launch"
        private const val ARG_EMBEDDED = "embedded"

        /** Las dos mitades de WizardStepAnimator.transitionSteps (320 ms cada una) y un margen. */
        private const val TV_FOCUS_AFTER_TRANSITION_MS = 700L

        fun newInstance(
            firstLaunch: Boolean = false,
            embedded: Boolean = false,
            playlistId: Long? = null,
            playlistType: PlaylistType? = null
        ): PlaylistWizardFragment {
            return PlaylistWizardFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_FIRST_LAUNCH, firstLaunch)
                    putBoolean(ARG_EMBEDDED, embedded)
                    playlistId?.let { putLong(ARG_PLAYLIST_ID, it) }
                    playlistType?.let { putSerializable(ARG_PLAYLIST_TYPE, it) }
                }
            }
        }
    }
}

package com.trama.trama.ui.fragments.settings

import com.trama.trama.data.sports.SportsNames
import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.GridLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.core.view.isVisible
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsCatalogItem
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.databinding.FragmentSettingsSportsBinding
import com.trama.trama.ui.common.requireAppContainer
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.fragments.SettingsFragment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SportsSettingsFragment :
    BaseFragment<FragmentSettingsSportsBinding>(FragmentSettingsSportsBinding::inflate) {

    private data class SportCheckboxEntry(
        val name: String,
        val checkbox: CheckBox
    )

    private lateinit var viewModel: SportsSettingsViewModel
    private lateinit var priorityAdapter: SportsPriorityAdapter
    private lateinit var featuredAdapter: SportsFeaturedRulesAdapter
    private lateinit var channelsCategoryAdapter: SportsChannelsCategoryAdapter
    private lateinit var teamSuggestionsAdapter: SportsAutocompleteResultsAdapter
    private lateinit var tournamentSuggestionsAdapter: SportsAutocompleteResultsAdapter
    private lateinit var prioritySportSuggestionsAdapter: SportsAutocompleteResultsAdapter

    private val sportPriorities = mutableListOf<String>()
    private val featuredRules = mutableListOf<SportsFeaturedRule>()
    private val sportCheckboxes = mutableListOf<SportCheckboxEntry>()
    private var editingRule: SportsFeaturedRule? = null
    private var lastFilterSports: List<String>? = null
    private var sportsFilterExpanded = false
    private var channelsSectionExpanded = false
    private var prioritySectionExpanded = false
    private var featuredSectionExpanded = false
    private var pendingChannelSelectionSave = false
    private var pendingSportPrioritiesSave = false
    private var pendingFeaturedRulesSave = false
    private var channelSelectionSaveJob: Job? = null
    private var lastChannelCategories: List<com.trama.trama.data.model.sports.SportsChannelCategoryOption>? = null
    private var lastChannelSelection: com.trama.trama.data.model.sports.SportsChannelSelection? = null

    private enum class ExpandableSportsSection {
        PRIORITY,
        FEATURED,
        CHANNELS
    }

    private var teamItems: List<SportsAutocompleteItem> = emptyList()
    private var leagueItems: List<SportsAutocompleteItem> = emptyList()
    private var sportItems: List<SportsAutocompleteItem> = emptyList()
    private var teamsAutocompleteEnabled = true
    private var sportsAutocompleteEnabled = true
    private var suppressFeaturedRuleSelection = false
    private var suppressNotificationsSwitch = false
    private var priorityTouchHelper: ItemTouchHelper? = null
    private var featuredTouchHelper: ItemTouchHelper? = null

    override fun initComponents() {
        val container = requireAppContainer()
        viewModel = ViewModelProvider(
            this,
            container.sportsSettingsViewModelFactory()
        )[SportsSettingsViewModel::class.java]

        priorityAdapter = SportsPriorityAdapter(
            sports = sportPriorities,
            onChanged = {
                pendingSportPrioritiesSave = true
                viewLifecycleOwner.lifecycleScope.launch {
                    viewModel.saveSportPriorities(sportPriorities.toList())
                    pendingSportPrioritiesSave = false
                }
            },
            onStartDrag = { holder -> priorityTouchHelper?.startDrag(holder) }
        )
        channelsCategoryAdapter = SportsChannelsCategoryAdapter {
            pendingChannelSelectionSave = true
            channelSelectionSaveJob?.cancel()
            channelSelectionSaveJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(400)
                runCatching {
                    viewModel.saveChannelSelection(channelsCategoryAdapter.currentSelection())
                }
                pendingChannelSelectionSave = false
            }
        }
        featuredAdapter = SportsFeaturedRulesAdapter(
            rules = featuredRules,
            onChanged = {
                pendingFeaturedRulesSave = true
                viewLifecycleOwner.lifecycleScope.launch {
                    viewModel.saveFeaturedRules(featuredRules.toList())
                    pendingFeaturedRulesSave = false
                }
            },
            onSelected = selected@{ rule ->
                if (suppressFeaturedRuleSelection) return@selected
                editingRule = rule
                binding.inputTorneo.setText(rule.torneo)
                binding.inputEvento.setText(rule.evento)
                binding.cbExcludeYouth.isChecked = rule.excluirJuveniles
                binding.cbExcludeFemale.isChecked = rule.excluirFemeninos
                markSports(listOf(rule.deporte))
                hideSuggestions()
                updateEditModeUi()
            },
            onStartDrag = { holder -> featuredTouchHelper?.startDrag(holder) }
        )

        teamSuggestionsAdapter = SportsAutocompleteResultsAdapter { item ->
            binding.inputEvento.setText(item.teamOrPlayer)
            if (item.tournament.isNotBlank()) binding.inputTorneo.setText(item.tournament)
            markSports(item.sports)
            hideTeamSuggestions()
            binding.inputEvento.clearFocus()
        }
        tournamentSuggestionsAdapter = SportsAutocompleteResultsAdapter { item ->
            binding.inputTorneo.setText(item.tournament)
            if (item.teamOrPlayer.isNotBlank()) binding.inputEvento.setText(item.teamOrPlayer)
            markSports(item.sports)
            hideTournamentSuggestions()
            binding.inputTorneo.clearFocus()
        }
        prioritySportSuggestionsAdapter = SportsAutocompleteResultsAdapter { item ->
            binding.etExtraSportPriority.setText(item.displayName)
            hidePrioritySportSuggestions()
            binding.etExtraSportPriority.clearFocus()
        }

        binding.rvSportPriorities.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSportPriorities.adapter = priorityAdapter
        binding.rvSportPriorities.isNestedScrollingEnabled = false
        priorityTouchHelper = ItemTouchHelper(SportsDragCallback(priorityAdapter) {
            pendingSportPrioritiesSave = true
            viewLifecycleOwner.lifecycleScope.launch {
                viewModel.saveSportPriorities(sportPriorities.toList())
                pendingSportPrioritiesSave = false
            }
        }).also { it.attachToRecyclerView(binding.rvSportPriorities) }

        binding.rvFeaturedRules.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFeaturedRules.adapter = featuredAdapter
        binding.rvFeaturedRules.isNestedScrollingEnabled = false
        featuredTouchHelper = ItemTouchHelper(SportsDragCallback(featuredAdapter) {
            pendingFeaturedRulesSave = true
            viewLifecycleOwner.lifecycleScope.launch {
                viewModel.saveFeaturedRules(featuredRules.toList())
                pendingFeaturedRulesSave = false
            }
        }).also { it.attachToRecyclerView(binding.rvFeaturedRules) }

        binding.rvSportsChannels.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSportsChannels.adapter = channelsCategoryAdapter

        setupSuggestionsList(binding.rvTeamSuggestions, teamSuggestionsAdapter)
        setupSuggestionsList(binding.rvTournamentSuggestions, tournamentSuggestionsAdapter)
        setupSuggestionsList(binding.rvSportPrioritySuggestions, prioritySportSuggestionsAdapter)

        setupAccordions()
        setupAutocompleteFields()
        setupSuggestionsBackBehavior()
        updateEditModeUi()
    }

    private fun setupSuggestionsBackBehavior() {
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (dismissSuggestionsIfVisible()) return
                    val settings = parentFragment as? SettingsFragment
                    if (settings?.handleBack() == true) return
                    isEnabled = false
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        )
    }

    private fun dismissSuggestionsIfVisible(): Boolean {
        val suggestionsVisible = binding.rvTeamSuggestions.isVisible ||
            binding.rvTournamentSuggestions.isVisible ||
            binding.rvSportPrioritySuggestions.isVisible
        if (!suggestionsVisible) return false
        hideSuggestions()
        hideKeyboard()
        return true
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(InputMethodManager::class.java) ?: return
        view?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
    }

    override fun initListeners() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    if (state.isLoading) return@collect
                    suppressNotificationsSwitch = true
                    binding.switchSportsNotifications.isChecked = state.featuredAutoRemindersEnabled
                    suppressNotificationsSwitch = false
                    syncSportPriorities(state.sportPriorities)
                    syncFeaturedRules(state.featuredRules)
                    applySportCatalog(state.catalogItems)
                    syncFilterSportsGrid(state.filterSports)
                    applyChannelCategories(state.channelCategories, state.channelSelection)
                    teamsAutocompleteEnabled = state.teamsAutocompleteEnabled
                    sportsAutocompleteEnabled = state.sportsAutocompleteEnabled
                    if (!teamsAutocompleteEnabled) {
                        hideTeamSuggestions()
                        hideTournamentSuggestions()
                        teamItems = emptyList()
                        leagueItems = emptyList()
                    } else if (teamItems.isEmpty() && leagueItems.isEmpty()) {
                        loadTeamsAndLeaguesCatalog()
                    }
                    if (!sportsAutocompleteEnabled) {
                        hidePrioritySportSuggestions()
                    }
                }
            }
        }

        binding.btnAddSportPriority.setOnClickListener {
            val extra = binding.etExtraSportPriority.text.toString()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (extra.isEmpty()) {
                Toast.makeText(requireContext(), R.string.sports_settings_no_valid_sport, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewLifecycleOwner.lifecycleScope.launch {
                if (!viewModel.addSportPriorities(extra)) {
                    Toast.makeText(requireContext(), R.string.sports_settings_no_valid_sport, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                binding.etExtraSportPriority.setText("")
                hidePrioritySportSuggestions()
            }
        }

        binding.tvClearFeaturedForm.setOnClickListener { clearFeaturedForm() }
        binding.btnSaveFeaturedRule.setOnClickListener { submitFeaturedRule() }

        binding.switchSportsNotifications.setOnCheckedChangeListener { _, checked ->
            if (suppressNotificationsSwitch) return@setOnCheckedChangeListener
            viewLifecycleOwner.lifecycleScope.launch {
                viewModel.setFeaturedAutoRemindersEnabled(checked)
            }
        }
    }

    private fun submitFeaturedRule() {
        viewLifecycleOwner.lifecycleScope.launch {
            val capturedEditingRule = editingRule
            val selectedSports = selectedSports()
            val tournament = binding.inputTorneo.text.toString()
            val eventName = binding.inputEvento.text.toString()
            val excludeYouth = binding.cbExcludeYouth.isChecked
            val excludeFemale = binding.cbExcludeFemale.isChecked

            suppressFeaturedRuleSelection = true
            clearFeaturedForm()

            val result = viewModel.addFeaturedRule(
                selectedSports = selectedSports,
                tournament = tournament,
                eventName = eventName,
                excludeYouth = excludeYouth,
                excludeFemale = excludeFemale,
                editingRule = capturedEditingRule
            )

            if (result.errorMessage != null) {
                suppressFeaturedRuleSelection = false
                Toast.makeText(requireContext(), result.errorMessage, Toast.LENGTH_SHORT).show()
                return@launch
            }
            applyFeaturedRules(result.rules)
            suppressFeaturedRuleSelection = false
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applySportPriorities(items: List<String>) {
        sportPriorities.clear()
        sportPriorities.addAll(items)
        priorityAdapter.notifyDataSetChanged()
        bindingOrNull?.rvSportPriorities?.post {
            bindingOrNull?.rvSportPriorities?.requestLayout()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applyFeaturedRules(items: List<SportsFeaturedRule>) {
        featuredRules.clear()
        featuredRules.addAll(items)
        featuredAdapter.notifyDataSetChanged()
        bindingOrNull?.rvFeaturedRules?.post {
            bindingOrNull?.rvFeaturedRules?.requestLayout()
        }
    }

    private fun syncSportPriorities(items: List<String>) {
        if (pendingSportPrioritiesSave) return
        if (sportPriorities == items) return
        applySportPriorities(items)
    }

    private fun syncFeaturedRules(items: List<SportsFeaturedRule>) {
        if (pendingFeaturedRulesSave) return
        if (featuredRules == items) return
        applyFeaturedRules(items)
    }

    private fun setupAccordions() {
        sportsFilterExpanded = false
        channelsSectionExpanded = false
        prioritySectionExpanded = false
        featuredSectionExpanded = false

        collapseAllExpandableSections()
        binding.checkboxContainerDeportes.visibility = View.GONE
        binding.iconAcordeon.setImageResource(R.drawable.ic_arrow_right)

        binding.headerChannelsSection.setOnClickListener {
            toggleExpandableSection(ExpandableSportsSection.CHANNELS)
        }

        binding.headerPrioritySection.setOnClickListener {
            toggleExpandableSection(ExpandableSportsSection.PRIORITY)
        }

        binding.headerFeaturedSection.setOnClickListener {
            toggleExpandableSection(ExpandableSportsSection.FEATURED)
        }

        binding.headerAcordeonDeportes.setOnClickListener {
            sportsFilterExpanded = !sportsFilterExpanded
            binding.checkboxContainerDeportes.visibility =
                if (sportsFilterExpanded) View.VISIBLE else View.GONE
            binding.iconAcordeon.setImageResource(
                if (sportsFilterExpanded) R.drawable.ic_arrow_down else R.drawable.ic_arrow_right
            )
        }
    }

    private fun toggleExpandableSection(section: ExpandableSportsSection) {
        val willExpand = when (section) {
            ExpandableSportsSection.PRIORITY -> !prioritySectionExpanded
            ExpandableSportsSection.FEATURED -> !featuredSectionExpanded
            ExpandableSportsSection.CHANNELS -> !channelsSectionExpanded
        }
        collapseAllExpandableSections()
        if (willExpand) {
            expandSection(section)
        }
    }

    private fun collapseAllExpandableSections() {
        prioritySectionExpanded = false
        featuredSectionExpanded = false
        channelsSectionExpanded = false

        binding.contentPrioritySection.visibility = View.GONE
        binding.contentFeaturedSection.visibility = View.GONE
        binding.contentChannelsSection.visibility = View.GONE

        binding.iconPriorityAccordion.setImageResource(R.drawable.ic_arrow_right)
        binding.iconFeaturedAccordion.setImageResource(R.drawable.ic_arrow_right)
        binding.iconChannelsAccordion.setImageResource(R.drawable.ic_arrow_right)
    }

    private fun expandSection(section: ExpandableSportsSection) {
        when (section) {
            ExpandableSportsSection.PRIORITY -> {
                prioritySectionExpanded = true
                binding.contentPrioritySection.visibility = View.VISIBLE
                binding.iconPriorityAccordion.setImageResource(R.drawable.ic_arrow_down)
            }
            ExpandableSportsSection.FEATURED -> {
                featuredSectionExpanded = true
                binding.contentFeaturedSection.visibility = View.VISIBLE
                binding.iconFeaturedAccordion.setImageResource(R.drawable.ic_arrow_down)
            }
            ExpandableSportsSection.CHANNELS -> {
                channelsSectionExpanded = true
                binding.contentChannelsSection.visibility = View.VISIBLE
                binding.iconChannelsAccordion.setImageResource(R.drawable.ic_arrow_down)
            }
        }
    }

    private fun ensureSportsFilterExpanded() {
        if (!featuredSectionExpanded) {
            collapseAllExpandableSections()
            expandSection(ExpandableSportsSection.FEATURED)
        }
        if (sportsFilterExpanded) return
        sportsFilterExpanded = true
        binding.checkboxContainerDeportes.visibility = View.VISIBLE
        binding.iconAcordeon.setImageResource(R.drawable.ic_arrow_down)
    }

    private fun setupSuggestionsList(
        recyclerView: RecyclerView,
        adapter: SportsAutocompleteResultsAdapter
    ) {
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
        recyclerView.isNestedScrollingEnabled = true
    }

    private fun setupAutocompleteFields() {
        binding.inputEvento.addTextChangedListener(suggestionWatcher(
            source = { teamItems },
            adapter = teamSuggestionsAdapter,
            listView = binding.rvTeamSuggestions,
            anchor = binding.inputEvento,
            enabled = { teamsAutocompleteEnabled }
        ))
        binding.inputTorneo.addTextChangedListener(suggestionWatcher(
            source = { leagueItems },
            adapter = tournamentSuggestionsAdapter,
            listView = binding.rvTournamentSuggestions,
            anchor = binding.inputTorneo,
            enabled = { teamsAutocompleteEnabled }
        ))
        binding.etExtraSportPriority.addTextChangedListener(suggestionWatcher(
            source = { sportItems },
            adapter = prioritySportSuggestionsAdapter,
            listView = binding.rvSportPrioritySuggestions,
            anchor = binding.etExtraSportPriority,
            enabled = { sportsAutocompleteEnabled }
        ))

        binding.inputEvento.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                scrollToView(binding.inputEvento)
                updateSuggestions(
                    query = binding.inputEvento.text.toString(),
                    source = teamItems,
                    adapter = teamSuggestionsAdapter,
                    listView = binding.rvTeamSuggestions,
                    enabled = teamsAutocompleteEnabled
                )
            } else {
                hideTeamSuggestions()
            }
        }
        binding.inputTorneo.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                scrollToView(binding.inputTorneo)
                updateSuggestions(
                    query = binding.inputTorneo.text.toString(),
                    source = leagueItems,
                    adapter = tournamentSuggestionsAdapter,
                    listView = binding.rvTournamentSuggestions,
                    enabled = teamsAutocompleteEnabled
                )
            } else {
                hideTournamentSuggestions()
            }
        }
        binding.etExtraSportPriority.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                scrollToView(binding.etExtraSportPriority)
                updateSuggestions(
                    query = binding.etExtraSportPriority.text.toString(),
                    source = sportItems,
                    adapter = prioritySportSuggestionsAdapter,
                    listView = binding.rvSportPrioritySuggestions,
                    enabled = sportsAutocompleteEnabled
                )
            } else {
                hidePrioritySportSuggestions()
            }
        }
    }

    private fun applySportCatalog(items: List<SportsCatalogItem>) {
        sportItems = SportsAutocompleteCatalog.fromSports(items)
    }

    private fun suggestionWatcher(
        source: () -> List<SportsAutocompleteItem>,
        adapter: SportsAutocompleteResultsAdapter,
        listView: RecyclerView,
        anchor: EditText,
        enabled: () -> Boolean
    ) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (!anchor.hasFocus()) return
            updateSuggestions(s?.toString().orEmpty(), source(), adapter, listView, enabled())
            scrollToView(anchor)
        }
    }

    private fun updateSuggestions(
        query: String,
        source: List<SportsAutocompleteItem>,
        adapter: SportsAutocompleteResultsAdapter,
        listView: RecyclerView,
        enabled: Boolean
    ) {
        if (!enabled) {
            listView.visibility = View.GONE
            return
        }
        val results = if (query.isBlank()) {
            emptyList()
        } else {
            source.filter { it.matches(query) }.take(MAX_SUGGESTIONS)
        }
        adapter.submitList(results)
        listView.visibility = if (results.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun scrollToView(target: View) {
        val rootBinding = bindingOrNull ?: return
        rootBinding.scrollSportsSettings.post {
            val b = bindingOrNull ?: return@post
            val scrollView = b.scrollSportsSettings
            val suggestionsView = when (target.id) {
                b.inputTorneo.id -> b.rvTournamentSuggestions
                b.inputEvento.id -> b.rvTeamSuggestions
                b.etExtraSportPriority.id -> b.rvSportPrioritySuggestions
                else -> null
            }
            val anchor = if (suggestionsView?.visibility == View.VISIBLE) suggestionsView else target
            val offset = (anchor.top - resources.getDimensionPixelSize(R.dimen.settings_title_margin_with_menu))
                .coerceAtLeast(0)
            scrollView.smoothScrollTo(0, offset)
        }
    }

    private fun hideSuggestions() {
        hideTeamSuggestions()
        hideTournamentSuggestions()
        hidePrioritySportSuggestions()
    }

    private fun hideTeamSuggestions() {
        bindingOrNull?.rvTeamSuggestions?.visibility = View.GONE
    }

    private fun hideTournamentSuggestions() {
        bindingOrNull?.rvTournamentSuggestions?.visibility = View.GONE
    }

    private fun hidePrioritySportSuggestions() {
        bindingOrNull?.rvSportPrioritySuggestions?.visibility = View.GONE
    }

    private fun applyChannelCategories(
        categories: List<com.trama.trama.data.model.sports.SportsChannelCategoryOption>,
        selection: com.trama.trama.data.model.sports.SportsChannelSelection
    ) {
        if (pendingChannelSelectionSave) return
        if (categories == lastChannelCategories && selection == lastChannelSelection) return
        lastChannelCategories = categories
        lastChannelSelection = selection
        binding.tvChannelsEmpty.visibility =
            if (categories.isEmpty()) View.VISIBLE else View.GONE
        binding.rvSportsChannels.visibility =
            if (categories.isEmpty()) View.GONE else View.VISIBLE
        channelsCategoryAdapter.submit(categories, selection)
    }

    private fun syncFilterSportsGrid(sports: List<String>) {
        if (lastFilterSports == sports && sportCheckboxes.isNotEmpty()) return
        applyFilterSportsGrid(sports)
    }

    private fun applyFilterSportsGrid(sports: List<String>) {
        val previouslyChecked = sportCheckboxes
            .filter { it.checkbox.isChecked }
            .map { it.name }
            .toSet()
        binding.checkboxContainerDeportes.removeAllViews()
        sportCheckboxes.clear()
        sports.forEach { sport ->
            val checkBox = CheckBox(requireContext()).apply {
                text = SportsNames.sport(sport)
                isChecked = previouslyChecked.contains(sport)
                setTextColor(requireContext().getColor(R.color.text_light))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(4, 4, 4, 4)
                }
            }
            sportCheckboxes.add(SportCheckboxEntry(sport, checkBox))
            binding.checkboxContainerDeportes.addView(checkBox)
        }
        lastFilterSports = sports
    }

    private fun loadTeamsAndLeaguesCatalog() {
        if (!teamsAutocompleteEnabled) return
        viewLifecycleOwner.lifecycleScope.launch {
            val repository = requireAppContainer().sportsRepository
            val localTeams = repository.getTeamsLocal()
            val localLeagues = repository.getLeaguesLocal()
            if (localTeams.isNotEmpty() || localLeagues.isNotEmpty()) {
                applyTeamsAndLeaguesCatalog(localTeams, localLeagues)
            }

            val teams = repository.getTeams()
            val leagues = repository.getLeagues()
            applyTeamsAndLeaguesCatalog(teams, leagues)
        }
    }

    private fun applyTeamsAndLeaguesCatalog(
        teams: List<com.trama.trama.data.model.sports.SportsTeamRecord>,
        leagues: List<com.trama.trama.data.model.sports.SportsLeagueRecord>
    ) {
        teamItems = SportsAutocompleteCatalog.fromTeams(teams)
        leagueItems = SportsAutocompleteCatalog.fromLeagues(leagues)
    }

    private fun selectedSports(): List<String> =
        sportCheckboxes.filter { it.checkbox.isChecked }.map { it.name }

    private fun markSports(sports: List<String>) {
        sportCheckboxes.forEach { entry ->
            entry.checkbox.isChecked = sports.any { it.equals(entry.name, ignoreCase = true) }
        }
    }

    private fun clearFeaturedForm() {
        editingRule = null
        hideKeyboard()
        binding.inputEvento.clearFocus()
        binding.inputTorneo.clearFocus()
        binding.inputTorneo.text?.clear()
        binding.inputEvento.text?.clear()
        binding.cbExcludeYouth.isChecked = false
        binding.cbExcludeFemale.isChecked = false
        sportCheckboxes.forEach { it.checkbox.isChecked = false }
        hideSuggestions()
        updateEditModeUi()
    }

    private fun updateEditModeUi() {
        binding.btnSaveFeaturedRule.setText(
            if (editingRule != null) {
                R.string.sports_settings_update
            } else {
                R.string.sports_settings_add_featured
            }
        )
    }

    companion object {
        private const val MAX_SUGGESTIONS = 8
    }
}

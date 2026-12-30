package com.trama.trama.ui.fragments.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.data.repository.SportsChannelsRepository
import com.trama.trama.data.repository.SportsRepository
import com.trama.trama.data.sports.SportsCatalogMatch
import com.trama.trama.data.sports.SportsExclusionProvider
import com.trama.trama.ui.sports.SportsConfigNotifier
import com.trama.trama.ui.sports.SportsSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class SportsSettingsUiState(
    val isLoading: Boolean = true,
    val featuredAutoRemindersEnabled: Boolean = true,
    val sportPriorities: List<String> = emptyList(),
    val featuredRules: List<SportsFeaturedRule> = emptyList(),
    val catalogSports: List<String> = emptyList(),
    val catalogItems: List<com.trama.trama.data.model.sports.SportsCatalogItem> = emptyList(),
    val teamsAutocompleteEnabled: Boolean = true,
    val sportsAutocompleteEnabled: Boolean = true,
    val channelCategories: List<SportsChannelCategoryOption> = emptyList(),
    val channelSelection: SportsChannelSelection = SportsChannelSelection(),
    /** El escaneo de canales deportivos (`loadCategoriesForSettings`) puede tardar con playlists
     *  grandes; hasta que termina se muestra una barra de progreso en "Canales deportivos". */
    val channelsLoading: Boolean = true
) {
    val filterSports: List<String>
        get() = catalogSports
}

data class AddFeaturedRuleResult(
    val errorMessage: String? = null,
    val rules: List<SportsFeaturedRule> = emptyList()
)

private const val NAMES_WAIT_MS = 3000L

class SportsSettingsViewModel(
    private val sportsRepository: SportsRepository,
    private val sportsChannelsRepository: SportsChannelsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SportsSettingsUiState())
    val uiState: StateFlow<SportsSettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            // Preferencias del usuario (BD local): se publican de inmediato, sin esperar al
            // escaneo de canales ni a la red. Antes, todo esto quedaba bloqueado detrás de
            // loadCategoriesForSettings(), que con playlists grandes tarda mucho, y la pantalla
            // entera aparecía vacía (prioridades, eventos destacados, catálogo, autocompletado).
            // Los nombres traducidos se esperan un momento; si el servidor no responde, sale en español.
            kotlinx.coroutines.withTimeoutOrNull(NAMES_WAIT_MS) { sportsRepository.refreshChannelsIfNeeded() }
            _uiState.update { state ->
                state.copy(
                    isLoading = false,
                    featuredAutoRemindersEnabled = sportsRepository.isFeaturedAutoRemindersEnabled(),
                    sportPriorities = sportsRepository.getSportPriorityNames(),
                    featuredRules = sportsRepository.getFeaturedRules(),
                    catalogSports = sportsRepository.getSportCatalogNames(),
                    catalogItems = sportsRepository.getSportCatalogItems(),
                    teamsAutocompleteEnabled = sportsRepository.isTeamsAutocompleteEnabled(),
                    sportsAutocompleteEnabled = sportsRepository.isSportsCatalogAutocompleteEnabled()
                )
            }

            launch {
                runCatching {
                    val channelCategories = sportsChannelsRepository.loadCategoriesForSettings()
                    val channelSelection = sportsChannelsRepository.getSavedSelection(channelCategories)
                    _uiState.update { state ->
                        state.copy(
                            channelCategories = channelCategories,
                            channelSelection = channelSelection,
                            channelsLoading = false
                        )
                    }
                }.onFailure {
                    _uiState.update { it.copy(channelsLoading = false) }
                }
            }

            launch {
                sportsRepository.refreshSportsCatalogIfNeeded(forceRefresh = false)
                sportsRepository.refreshTeamsAndLeagues(forceRefresh = false)
                _uiState.update { state ->
                    state.copy(
                        catalogSports = sportsRepository.getSportCatalogNames(),
                        catalogItems = sportsRepository.getSportCatalogItems()
                    )
                }
            }
        }
    }

    suspend fun saveChannelSelection(selection: SportsChannelSelection) {
        withContext(Dispatchers.IO) {
            sportsChannelsRepository.saveVisibleSelection(_uiState.value.channelCategories, selection)
            sportsRepository.onSportsChannelsSelectionChanged()
        }
        _uiState.value = _uiState.value.copy(channelSelection = selection)
        SportsSession.invalidate()
        SportsConfigNotifier.notifyConfigChanged()
    }

    suspend fun addSportPriorities(newSports: List<String>): Boolean {
        val existing = _uiState.value.sportPriorities.map { it.lowercase() }.toSet()
        val toAdd = SportsCatalogMatch.onlyListed(newSports, _uiState.value.filterSports)
            .filter { it.lowercase() !in existing }
        if (toAdd.isEmpty()) return false
        saveSportPriorities(_uiState.value.sportPriorities + toAdd)
        return true
    }

    suspend fun saveSportPriorities(sports: List<String>) {
        val normalized = sports.toList()
        _uiState.value = _uiState.value.copy(sportPriorities = normalized)
        sportsRepository.saveSportPriorities(normalized)
        SportsConfigNotifier.notifyConfigChanged()
    }

    suspend fun setFeaturedAutoRemindersEnabled(enabled: Boolean) {
        sportsRepository.setFeaturedAutoRemindersEnabled(enabled)
        _uiState.value = _uiState.value.copy(featuredAutoRemindersEnabled = enabled)
    }

    suspend fun saveFeaturedRules(rules: List<SportsFeaturedRule>) {
        val normalized = rules.toList()
        _uiState.value = _uiState.value.copy(featuredRules = normalized)
        sportsRepository.saveFeaturedRules(normalized)
        SportsConfigNotifier.notifyConfigChanged()
    }

    suspend fun addFeaturedRule(
        selectedSports: List<String>,
        tournament: String,
        eventName: String,
        excludeYouth: Boolean,
        excludeFemale: Boolean,
        editingRule: SportsFeaturedRule?
    ): AddFeaturedRuleResult {
        // Una regla antigua con un deporte que ya no está en la lista lo conserva: vaciarlo la
        // convertiría en «todos los deportes».
        val unlisted = editingRule?.deporte.orEmpty().takeIf { sport ->
            sport.isNotBlank() && SportsCatalogMatch.onlyListed(listOf(sport), _uiState.value.filterSports).isEmpty()
        }
        val sportsInput = selectedSports.filter { it.isNotBlank() }.distinct()
            .ifEmpty { listOfNotNull(unlisted) }
        val tournamentInput = tournament.trim()
        val eventInput = eventName.trim()

        if (sportsInput.isEmpty() && tournamentInput.isEmpty() && eventInput.isEmpty()) {
            return AddFeaturedRuleResult(
                errorMessage = "Indica al menos un deporte, torneo o evento"
            )
        }

        val sports = sportsInput.ifEmpty { listOf("") }
        val tournaments = tournamentInput.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("") }
        val events = eventInput.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("") }

        val newRules = sports.flatMap { sport ->
            tournaments.flatMap { torneo ->
                events.map { evento ->
                    SportsFeaturedRule(
                        id = editingRule?.id ?: UUID.randomUUID().toString(),
                        deporte = sport,
                        torneo = torneo,
                        evento = evento,
                        excluirJuveniles = excludeYouth,
                        excluirFemeninos = excludeFemale,
                        terminaConInferior = SportsExclusionProvider.palabrasFinalesInferiores.any {
                            torneo.endsWith(it, ignoreCase = true) || evento.endsWith(it, ignoreCase = true)
                        },
                        sortOrder = 0
                    )
                }
            }
        }

        val current = _uiState.value.featuredRules.toMutableList()
        if (editingRule != null && newRules.size == 1) {
            val index = current.indexOfFirst { it.id == editingRule.id }
            if (index >= 0) {
                current[index] = newRules.first()
            } else {
                current.addAll(newRules)
            }
        } else {
            current.addAll(newRules)
        }

        val normalized = current.toList()
        saveFeaturedRules(normalized)
        return AddFeaturedRuleResult(rules = normalized)
    }
}

package com.trama.trama.ui.fragments.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.data.repository.ParentalChannelsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ParentalSettingsUiState(
    val isLoading: Boolean = true,
    val channelCategories: List<SportsChannelCategoryOption> = emptyList(),
    val channelSelection: SportsChannelSelection = SportsChannelSelection()
)

class ParentalSettingsViewModel(
    private val parentalChannelsRepository: ParentalChannelsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ParentalSettingsUiState())
    val uiState: StateFlow<ParentalSettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val categories = parentalChannelsRepository.loadCategoriesForSettings()
            val selection = parentalChannelsRepository.getSavedSelection(categories)
            _uiState.value = ParentalSettingsUiState(
                isLoading = false,
                channelCategories = categories,
                channelSelection = selection
            )
        }
    }

    suspend fun saveChannelSelection(selection: SportsChannelSelection) {
        parentalChannelsRepository.saveSelection(selection)
        _uiState.value = _uiState.value.copy(channelSelection = selection)
    }
}

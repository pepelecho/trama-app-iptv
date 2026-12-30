package com.trama.trama.data.repository

import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelSelection
import com.trama.trama.data.model.sports.SportsChannelSelectionCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ParentalChannelsRepository(
    private val sportsChannelsRepository: SportsChannelsRepository,
    private val configRepository: ConfigRepository
) {

    suspend fun loadCategoriesForSettings(): List<SportsChannelCategoryOption> =
        sportsChannelsRepository.loadCategoriesForSettings()

    suspend fun getSavedSelection(
        categories: List<SportsChannelCategoryOption>
    ): SportsChannelSelection = withContext(Dispatchers.IO) {
        if (categories.isEmpty()) return@withContext SportsChannelSelection()

        val saved = readSavedSelection()
        if (saved.selectedChannelKeys.isEmpty()) return@withContext saved

        val validKeys = categories.flatMap { category -> category.channels.map { it.key } }.toSet()
        val matchingKeys = saved.selectedChannelKeys.intersect(validKeys)
        if (matchingKeys == saved.selectedChannelKeys) return@withContext saved

        val normalized = saved.copy(selectedChannelKeys = matchingKeys)
        saveSelection(normalized)
        normalized
    }

    suspend fun saveSelection(selection: SportsChannelSelection) = withContext(Dispatchers.IO) {
        configRepository.setParentalBlockedChannelsJson(
            SportsChannelSelectionCodec.encode(selection)
        )
    }

    private suspend fun readSavedSelection(): SportsChannelSelection {
        val raw = configRepository.currentConfig().parentalBlockedChannelsJson
        return SportsChannelSelectionCodec.decode(raw)
    }
}

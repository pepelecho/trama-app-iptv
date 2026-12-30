package com.trama.trama.ui.player

import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem

object SeriesEpisodeNavigation {

    fun orderedEpisodes(item: CatalogItem): List<CatalogEpisode> =
        item.episodes.sortedWith(
            compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE })
        )

    fun currentEpisodeIndex(item: CatalogItem): Int {
        val episodes = orderedEpisodes(item)
        if (episodes.isEmpty()) return -1

        item.resumeEpisodeId?.takeIf { it.isNotBlank() }?.let { episodeId ->
            val index = episodes.indexOfFirst { it.id == episodeId }
            if (index >= 0) return index
        }

        val season = item.resumeSeason
        val episode = item.resumeEpisode
        if (season != null && episode != null) {
            val index = episodes.indexOfFirst { it.season == season && it.episode == episode }
            if (index >= 0) return index
        }
        return 0
    }

    fun previousEpisode(item: CatalogItem): CatalogEpisode? {
        val episodes = orderedEpisodes(item)
        val index = currentEpisodeIndex(item)
        if (index <= 0) return null
        return episodes.getOrNull(index - 1)
    }

    fun nextEpisode(item: CatalogItem): CatalogEpisode? {
        val episodes = orderedEpisodes(item)
        val index = currentEpisodeIndex(item)
        if (index < 0 || index + 1 >= episodes.size) return null
        return episodes[index + 1]
    }

    fun hasPreviousEpisode(item: CatalogItem): Boolean = previousEpisode(item) != null

    fun hasNextEpisode(item: CatalogItem): Boolean = nextEpisode(item) != null
}

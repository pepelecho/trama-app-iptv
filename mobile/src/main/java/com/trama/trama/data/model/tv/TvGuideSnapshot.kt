package com.trama.trama.data.model.tv

import com.trama.trama.data.model.playlists.AnalyzedItem

object TvGuideConstants {
    const val ALL_CHANNELS_ID = "__all_channels__"
    const val CHANNEL_BATCH_SIZE = 20
    const val EPG_INITIAL_ENRICH_COUNT = 12
    const val EPG_ENRICH_AHEAD = 8
    const val SCROLL_LOAD_THRESHOLD = 8
}

data class TvGuideCategory(
    val id: String,
    val name: String,
    val sourceCategoryId: String,
    val playlistId: Long?
)

data class TvGuideChannelEntry(
    val item: AnalyzedItem,
    val playlistId: Long,
    val playlistName: String,
    val categoryKey: String
)

/**
 * Solo categorías y metadatos de playlist — nunca canales. Sustituye a `TvGuideSnapshot`
 * (que cacheaba todos los canales de todas las categorías en memoria).
 * Los canales se piden por página con
 * `TvGuideRepository.loadChannelsPage`.
 */
data class TvGuideStructure(
    val categories: List<TvGuideCategory>,
    val playlistNames: Map<Long, String>,
    val showPlaylistLabels: Boolean,
    val cacheKey: Long
)

package com.trama.trama.data.model.playlists

import com.trama.trama.data.local.enums.PlaylistType

data class PlaylistAnalysisResult(
    val playlistType: PlaylistType,
    val channels: List<AnalyzedItem>,
    val movies: List<AnalyzedItem>,
    val series: List<AnalyzedSeries>,
    val liveCategories: List<XtreamCategory> = emptyList(),
    val vodCategories: List<XtreamCategory> = emptyList(),
    val seriesCategories: List<XtreamCategory> = emptyList()
)

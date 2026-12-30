package com.trama.trama.data.model.playlists

import com.trama.trama.data.catalog.CatalogIngestionSink

data class PlaylistAnalysisOutput(
    val result: PlaylistAnalysisResult,
    val ingestionSink: CatalogIngestionSink? = null
)

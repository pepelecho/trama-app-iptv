package com.trama.trama.data.model.playlists

data class SelectedCategories(
    val live: List<String> = emptyList(),
    val vod: List<String> = emptyList(),
    val series: List<String> = emptyList()
)

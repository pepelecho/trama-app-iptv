package com.trama.trama.ui.catalog.model

data class CatalogBrowseRow(
    val categoryId: String,
    val title: String,
    val items: List<CatalogItem>,
    val playlistId: Long? = null,
    val playlistName: String? = null
)

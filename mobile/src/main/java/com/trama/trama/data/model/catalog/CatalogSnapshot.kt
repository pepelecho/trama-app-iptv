package com.trama.trama.data.model.catalog

data class CatalogSnapshot(
    val kind: CatalogKind,
    val cacheKey: Long,
    val categories: List<CatalogCategory>,
    val itemsByCategory: Map<String, List<CatalogItem>>,
    val allItems: List<CatalogItem>,
    val playlistNames: Map<Long, String> = emptyMap(),
    val showPlaylistLabels: Boolean = false
) {
    fun playlistNameFor(playlistId: Long?): String? {
        if (playlistId == null) return null
        return playlistNames[playlistId]
    }

    fun itemsForCategory(categoryId: String): List<CatalogItem> {
        return when (categoryId) {
            CatalogConstants.CATEGORY_NOVEDADES -> allItems
                .sortedByDescending { it.sortKey }
                .take(CatalogConstants.NOVEDADES_LIMIT)
            CatalogConstants.PLACEHOLDER_CONTINUE -> emptyList()
            CatalogConstants.PLACEHOLDER_MY_LIST -> emptyList()
            else -> itemsByCategory[categoryId].orEmpty()
                .ifEmpty { itemsByCategory.values.flatten().filter { it.categoryId == categoryId } }
        }
    }

    fun findById(id: String): CatalogItem? {
        allItems.firstOrNull { it.id == id }?.let { return it }
        return itemsByCategory.values.asSequence()
            .flatten()
            .firstOrNull { it.id == id }
    }
}

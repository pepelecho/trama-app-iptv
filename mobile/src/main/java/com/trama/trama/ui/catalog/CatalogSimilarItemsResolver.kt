package com.trama.trama.ui.catalog

import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.CatalogRepository

class CatalogSimilarItemsResolver(
    private val catalogRepository: CatalogRepository
) {

    data class Request(
        val item: CatalogItem,
        val limit: Int = DEFAULT_LIMIT
    )

    suspend fun resolve(request: Request): List<CatalogItem> {
        val item = request.item
        if (item.id.isBlank()) return emptyList()
        val limit = request.limit.coerceAtLeast(1)

        resolveFromCategory(item, limit)?.let { return it }
        resolveSameCategoryFromSession(item, limit)?.let { return it }

        if (item.kind == CatalogKind.MOVIES || item.kind == CatalogKind.SERIES) {
            val genreMatches = catalogRepository.findSimilarItems(item, limit)
            if (genreMatches.isNotEmpty()) return genreMatches
        }

        return resolveFallback(item, limit)
    }

    private fun resolveSameCategoryFromSession(item: CatalogItem, limit: Int): List<CatalogItem>? {
        val snapshot = CatalogSession.get(item.kind) ?: return null
        return snapshot.itemsByCategory.values
            .flatten()
            .filter { matchesCategory(item, it) && it.id != item.id }
            .take(limit)
            .takeIf { it.isNotEmpty() }
    }

    private suspend fun resolveFromCategory(item: CatalogItem, limit: Int): List<CatalogItem>? {
        val snapshot = CatalogSession.get(item.kind)
        val storageKey = snapshot?.categories
            ?.find { category ->
                category.sourceId == item.categoryId || category.id == item.categoryId
            }
            ?.id
            ?: item.categoryId?.takeIf { it.isNotBlank() }
            ?: return null

        return catalogRepository.loadItemsForCategoryId(
            kind = item.kind,
            categoryStorageId = storageKey,
            limit = limit + 1
        )
            .filter { it.id != item.id }
            .take(limit)
            .takeIf { it.isNotEmpty() }
    }

    private suspend fun resolveFallback(item: CatalogItem, limit: Int): List<CatalogItem> {
        val snapshot = CatalogSession.get(item.kind)
        val sessionItems = snapshot?.allItems.orEmpty()
            .filter { it.id != item.id }
            .take(limit)
        if (sessionItems.isNotEmpty()) return sessionItems
        return catalogRepository.loadNovedadesItems(item.kind, limit)
            .filter { it.id != item.id }
    }

    private fun matchesCategory(source: CatalogItem, candidate: CatalogItem): Boolean {
        if (source.categoryId.isNullOrBlank()) return false
        return candidate.categoryId == source.categoryId
    }

    companion object {
        const val DEFAULT_LIMIT = CatalogConstants.SIMILAR_ITEMS_LIMIT
    }
}

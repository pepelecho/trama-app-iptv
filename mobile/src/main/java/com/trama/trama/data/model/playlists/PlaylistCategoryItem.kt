package com.trama.trama.data.model.playlists

data class PlaylistCategoryItem(
    val id: String,
    val name: String
)

data class CategoryGroups(
    val live: List<PlaylistCategoryItem> = emptyList(),
    val vod: List<PlaylistCategoryItem> = emptyList(),
    val series: List<PlaylistCategoryItem> = emptyList()
)

/**
 * Contadores reales de una lista (ver [PlaylistRepository.loadContentDiagnostics]): simples
 * `COUNT(*)` porque la deduplicación (películas por streamId/url, episodios por url) ya ocurre en
 * la ingesta, no aquí — canales cuenta todas las filas a propósito (una URL puede repetirse
 * legítimamente entre canales distintos), y series cuenta filas de `series`, no episodios.
 */
data class PlaylistContentDiagnostics(
    val channels: Int,
    val movies: Int,
    val series: Int
)

fun PlaylistAnalysisResult.toCategoryGroups(
    includeTv: Boolean,
    includeVod: Boolean
): CategoryGroups {
    return CategoryGroups(
        live = if (includeTv) liveCategories.toCategoryItems() else emptyList(),
        vod = if (includeVod) vodCategories.toCategoryItems() else emptyList(),
        series = if (includeVod) seriesCategories.toCategoryItems() else emptyList()
    )
}

fun List<AnalyzedItem>.toPlaylistCategories(): List<XtreamCategory> {
    return mapNotNull { item ->
        item.groupTitle?.trim()?.takeIf { title -> title.isNotEmpty() }
    }
        .distinct()
        .map { group -> XtreamCategory(categoryId = group, categoryName = group) }
}

fun List<AnalyzedSeries>.toSeriesPlaylistCategories(): List<XtreamCategory> {
    return mapNotNull { item ->
        item.groupTitle?.trim()?.takeIf { title -> title.isNotEmpty() }
    }
        .distinct()
        .map { group -> XtreamCategory(categoryId = group, categoryName = group) }
}

private fun List<XtreamCategory>.toCategoryItems(): List<PlaylistCategoryItem> {
    return mapNotNull { category ->
        val id = category.categoryId.trim()
        val name = category.categoryName.trim().ifBlank { id }
        if (id.isEmpty() && name.isEmpty()) null
        else PlaylistCategoryItem(id = id.ifBlank { name }, name = name)
    }.distinctBy { it.id }
}

fun CategoryGroups.mergeWithExisting(existing: StoredCategorySelection): StoredCategorySelection {
    return StoredCategorySelection(
        selection = SelectedCategories(
            live = filterExisting(existing.selection.live, live, existing.displayOrder.live),
            vod = filterExisting(existing.selection.vod, vod, existing.displayOrder.vod),
            series = filterExisting(existing.selection.series, series, existing.displayOrder.series)
        ),
        displayOrder = SelectedCategories(
            live = mergeDisplayOrder(existing.displayOrder.live.ifEmpty { existing.selection.live }, live),
            vod = mergeDisplayOrder(existing.displayOrder.vod.ifEmpty { existing.selection.vod }, vod),
            series = mergeDisplayOrder(
                existing.displayOrder.series.ifEmpty { existing.selection.series },
                series
            )
        ),
        catalog = CategoryGroups(
            live = mergeCatalogSection(existing.catalog.live, live),
            vod = mergeCatalogSection(existing.catalog.vod, vod),
            series = mergeCatalogSection(existing.catalog.series, series)
        )
    )
}

fun CategoryGroups.mergeWithExisting(existing: SelectedCategories): SelectedCategories {
    return mergeWithExisting(StoredCategorySelection(existing)).selection
}

private fun mergeDisplayOrder(
    savedOrder: List<String>,
    available: List<PlaylistCategoryItem>
): List<String> {
    if (available.isEmpty()) return emptyList()
    if (savedOrder.isEmpty()) return available.map { it.id }
    return orderCategoriesBySavedIds(available, savedOrder).map { it.id }
}

fun orderCategoriesBySavedIds(
    available: List<PlaylistCategoryItem>,
    savedOrder: List<String>
): List<PlaylistCategoryItem> {
    if (savedOrder.isEmpty()) return available
    val byId = available.associateBy { it.id }
    val ordered = savedOrder.mapNotNull { id -> byId[id]?.let { resolveDisplayItem(it, byId) } }
    val savedSet = savedOrder.toSet()
    val remaining = available
        .filter { it.id !in savedSet }
        .map { resolveDisplayItem(it, byId) }
    return ordered + remaining
}

fun mergeCatalogGroups(stored: CategoryGroups, fresh: CategoryGroups): CategoryGroups {
    return CategoryGroups(
        live = mergeCatalogSection(stored.live, fresh.live),
        vod = mergeCatalogSection(stored.vod, fresh.vod),
        series = mergeCatalogSection(stored.series, fresh.series)
    )
}

fun resolveCategoriesForDisplay(stored: StoredCategorySelection, fresh: CategoryGroups?): CategoryGroups {
    val merged = if (fresh == null) stored.catalog else mergeCatalogGroups(stored.catalog, fresh)
    return CategoryGroups(
        live = merged.live.orFromSelection(stored.selection.live, stored.catalog.live),
        vod = merged.vod.orFromSelection(stored.selection.vod, stored.catalog.vod),
        series = merged.series.orFromSelection(stored.selection.series, stored.catalog.series)
    )
}

private fun List<PlaylistCategoryItem>.orFromSelection(
    selectedIds: List<String>,
    catalogFallback: List<PlaylistCategoryItem>
): List<PlaylistCategoryItem> {
    if (isNotEmpty()) return this
    if (selectedIds.isEmpty()) return this
    val byId = catalogFallback.associateBy { it.id }
    return selectedIds.mapNotNull { id ->
        if (id.isBlank()) return@mapNotNull null
        byId[id] ?: PlaylistCategoryItem(id = id, name = id)
    }
}

fun PlaylistCategoryItem.displayLabel(): String {
    val trimmed = name.trim()
    if (trimmed.isNotEmpty() && trimmed != id) return trimmed
    if (trimmed.isNotEmpty()) return trimmed
    return id.trim()
}

private fun mergeCatalogSection(
    stored: List<PlaylistCategoryItem>,
    fresh: List<PlaylistCategoryItem>
): List<PlaylistCategoryItem> {
    if (fresh.isEmpty()) return stored
    if (stored.isEmpty()) return fresh
    val storedById = stored.associateBy { it.id }
    val mergedFresh = fresh.map { item ->
        resolveDisplayItem(item, storedById + fresh.associateBy { it.id })
    }
    val knownIds = mergedFresh.map { it.id }.toSet()
    val extras = stored.filter { it.id !in knownIds }.map { item ->
        resolveDisplayItem(item, storedById + fresh.associateBy { it.id })
    }
    return mergedFresh + extras
}

private fun resolveDisplayItem(
    item: PlaylistCategoryItem,
    lookup: Map<String, PlaylistCategoryItem>
): PlaylistCategoryItem {
    val freshName = item.name.trim()
    val storedName = lookup[item.id]?.name?.trim().orEmpty()
    val label = when {
        freshName.isNotEmpty() && freshName != item.id -> freshName
        storedName.isNotEmpty() && storedName != item.id -> storedName
        freshName.isNotEmpty() -> freshName
        storedName.isNotEmpty() -> storedName
        else -> ""
    }
    return PlaylistCategoryItem(id = item.id, name = label)
}

private fun filterExisting(
    saved: List<String>,
    available: List<PlaylistCategoryItem>,
    savedOrder: List<String> = emptyList()
): List<String> {
    if (available.isEmpty()) return emptyList()
    if (saved.isEmpty()) {
        if (savedOrder.isEmpty()) return available.map { it.id }
        return emptyList()
    }
    val availableIds = available.map { it.id }.toSet()
    // Categorías nunca vistas antes (ni seleccionadas ni conocidas en el orden guardado): la lista
    // las acaba de añadir, se seleccionan solas. Las que el usuario deseleccionó a propósito
    // (conocidas pero no en `saved`) no se tocan.
    val known = savedOrder.ifEmpty { saved }.toSet()
    val newIds = available.map { it.id }.filter { it !in known }
    return saved.filter { it in availableIds } + newIds
}

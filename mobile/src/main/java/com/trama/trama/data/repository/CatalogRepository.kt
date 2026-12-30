package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.EpisodeDao
import com.trama.trama.data.local.dao.MovieDao
import com.trama.trama.data.local.dao.SeriesDao
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.local.mapper.toCatalogItem
import com.trama.trama.data.model.catalog.CatalogCategory
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.catalog.CatalogSnapshot
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.orderCategoriesBySavedIds
import com.trama.trama.data.search.SearchTextMatcher
import com.trama.trama.ui.catalog.CatalogSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CatalogRepository(
    private val playlistRepository: PlaylistRepository,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao
) {

    private val structureCache = ConcurrentHashMap<CatalogKind, CatalogStructure>()
    // Se incrementa en cada invalidación. buildStructure() es suspend (Room +
    // playlistRepository) y puede tardar más para MOVIES que para SERIES al
    // tener catálogos más grandes; si el usuario activa/desactiva una lista
    // MIENTRAS una construcción vieja sigue en vuelo, esa construcción no debe
    // poder repoblar el caché por encima de la invalidación (TOCTOU) - de ahí
    // la comprobación de epoch en getOrBuildStructure().
    private val structureEpoch = AtomicInteger(0)

    fun invalidateStructureCache() {
        structureEpoch.incrementAndGet()
        structureCache.clear()
    }

    suspend fun hasMovieSources(): Boolean = withContext(Dispatchers.IO) {
        playlistRepository.getEnabledPlaylists().any { playlist ->
            if (!playlist.includeVod) return@any false
            val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
            val available = availableCategoriesFor(stored, playlist.id, CatalogKind.MOVIES)
            effectiveSelectedCategoryIds(stored, available, CatalogKind.MOVIES).isNotEmpty()
        }
    }

    suspend fun buildMetadataSnapshot(kind: CatalogKind): CatalogSnapshot = withContext(Dispatchers.IO) {
        val structure = getOrBuildStructure(kind)
        CatalogSnapshot(
            kind = structure.kind,
            cacheKey = structure.cacheKey,
            categories = structure.categories,
            itemsByCategory = emptyMap(),
            allItems = emptyList(),
            playlistNames = structure.playlistNames,
            showPlaylistLabels = structure.showPlaylistLabels
        )
    }

    /**
     * `maxCategories` es siempre explícito:
     * antes admitía `null` para cargar TODAS las categorías con hasta 10.000 ítems cada una —
     * una rama que ningún llamador usaba (`buildInitialBrowseSnapshot` siempre pasaba un valor),
     * así que se retiró en vez de dejarla como una carga sin límite alcanzable por error en el
     * futuro.
     */
    suspend fun buildInitialBrowseSnapshot(
        kind: CatalogKind,
        maxCategories: Int = CatalogConstants.INITIAL_CATEGORY_COUNT
    ): CatalogSnapshot = withContext(Dispatchers.IO) {
        try {
            val cached = structureCache[kind] != null
            val structureStartedAt = CatalogDebugLog.now()
            val structure = getOrBuildStructure(kind)
            val structureMs = CatalogDebugLog.elapsedMs(structureStartedAt)
            val categoriesToLoad = structure.categories.take(maxCategories)
            val itemsStartedAt = CatalogDebugLog.now()
            val snapshot = buildSnapshotFromStructure(structure, categoriesToLoad, CatalogConstants.ROW_ITEM_LIMIT)
            CatalogDebugLog.series(
                "QUERY snapshot kind=$kind structureCached=$cached structureMs=$structureMs " +
                    "itemsMs=${CatalogDebugLog.elapsedMs(itemsStartedAt)} categories=${structure.categories.size} " +
                    "categoriesQueried=${categoriesToLoad.size} categoriesWithItems=${snapshot.itemsByCategory.size} " +
                    "items=${snapshot.allItems.size}"
            )
            snapshot
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TramaLog.w(TAG, "Error al construir snapshot de catálogo", e)
            CatalogSnapshot(
                kind = kind,
                cacheKey = 0L,
                categories = emptyList(),
                itemsByCategory = emptyMap(),
                allItems = emptyList()
            )
        }
    }

    /**
     * Sin límite por defecto a propósito:
     * el único llamador que necesitaba "toda la categoría" (`CatalogMoreActivity`) ahora usa
     * [loadItemsPage], paginada de verdad. Este método sigue existiendo para quien ya pide un
     * límite acotado (p. ej. `CatalogSimilarItemsResolver`); exigir el límite explícito evita
     * que un futuro llamador reintroduzca sin querer una carga sin límite.
     */
    suspend fun loadItemsForCategoryId(
        kind: CatalogKind,
        categoryStorageId: String,
        limit: Int
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        val structure = getOrBuildStructure(kind)
        val category = structure.categories.find { it.id == categoryStorageId } ?: return@withContext emptyList()
        loadItemsForCategory(structure, category, limit)
    }

    data class CatalogItemsPage(
        val items: List<CatalogItem>,
        val hasMore: Boolean
    )

    /**
     * Página real de una categoría (`LIMIT`/`OFFSET` en Room) — para pantallas tipo "ver todo"
     * que no deben cargar la categoría entera en memoria.
     * A diferencia de [loadItemsForCategoryId] (que sigue existiendo tal cual para
     * quien ya pide un límite acotado, p. ej. `CatalogSimilarItemsResolver`), esta reporta si
     * quedan más páginas sin que el llamador necesite conocer el tamaño total de la categoría.
     */
    suspend fun loadItemsPage(
        kind: CatalogKind,
        categoryStorageId: String,
        offset: Int,
        limit: Int
    ): CatalogItemsPage = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext CatalogItemsPage(emptyList(), false)
        val structure = getOrBuildStructure(kind)
        val category = structure.categories.find { it.id == categoryStorageId }
            ?: return@withContext CatalogItemsPage(emptyList(), false)
        val rows = loadItemsForCategory(structure, category, limit + 1, offset)
        CatalogItemsPage(items = rows.take(limit), hasMore = rows.size > limit)
    }

    suspend fun loadLimitedItemsForCategories(
        kind: CatalogKind,
        categories: List<CatalogCategory>,
        limit: Int = CatalogConstants.ROW_ITEM_LIMIT
    ): Map<String, List<CatalogItem>> = withContext(Dispatchers.IO) {
        if (categories.isEmpty()) return@withContext emptyMap()
        val structure = getOrBuildStructure(kind)
        linkedMapOf<String, List<CatalogItem>>().apply {
            categories.forEach { category ->
                put(category.id, loadItemsForCategory(structure, category, limit))
            }
        }
    }

    suspend fun findItemById(
        kind: CatalogKind,
        itemId: String,
        playlistId: Long? = null
    ): CatalogItem? = withContext(Dispatchers.IO) {
        if (itemId.isBlank()) return@withContext null
        CatalogSession.get(kind)?.findById(itemId)?.let { return@withContext it }

        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeVod }
        for (playlist in playlists) {
            if (playlistId != null && playlist.id != playlistId) continue
            val found = when (kind) {
                CatalogKind.MOVIES -> movieDao.findById(playlist.id, itemId)?.toCatalogItem()
                CatalogKind.SERIES -> {
                    val entity = seriesDao.findByAnyId(playlist.id, itemId, itemId)
                    entity?.let {
                        val episodes = episodeDao.getBySeries(playlist.id, it.seriesId)
                        it.toCatalogItem(episodes)
                    }
                }
            }
            if (found != null) return@withContext found
        }
        null
    }

    suspend fun loadNovedadesItems(
        kind: CatalogKind,
        limit: Int = CatalogConstants.NOVEDADES_LIMIT
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        val structure = getOrBuildStructure(kind)
        val playlistIds = structure.contributions.map { it.playlistId }
        if (playlistIds.isEmpty()) return@withContext emptyList()
        when (kind) {
            CatalogKind.MOVIES -> movieDao.getNovedades(playlistIds, limit).map { it.toCatalogItem() }
            CatalogKind.SERIES -> seriesDao.getNovedades(playlistIds, limit).map { it.toCatalogItem() }
        }
    }

    suspend fun searchItems(
        kind: CatalogKind,
        normalizedQuery: String,
        limit: Int
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (normalizedQuery.length < SearchTextMatcher.MIN_QUERY_LENGTH || limit <= 0) {
            return@withContext emptyList()
        }
        val structure = getOrBuildStructure(kind)
        val playlistIds = structure.contributions.map { it.playlistId }
        if (playlistIds.isEmpty()) return@withContext emptyList()
        val ftsQuery = normalizedQuery.split(" ").filter { it.isNotBlank() }.joinToString(" ") { "$it*" }
        val likePattern = SearchTextMatcher.likePattern(normalizedQuery)

        // El índice FTS guarda el texto ORIGINAL (con tildes) y la consulta va normalizada (sin
        // ellas): una palabra acentuada no casaba. Por eso se busca además por `nameNormalized`
        // (ya sin diacríticos) y se unen los dos resultados, los de título primero.
        val byTitle = runCatching {
            when (kind) {
                CatalogKind.MOVIES -> movieDao.searchByNormalizedName(playlistIds, likePattern, limit).map { it.toCatalogItem() }
                CatalogKind.SERIES -> seriesDao.searchByNormalizedName(playlistIds, likePattern, limit).map { it.toCatalogItem() }
            }
        }
        val byFts = runCatching {
            when (kind) {
                CatalogKind.MOVIES -> movieDao.searchFts(playlistIds, ftsQuery, limit).map { it.toCatalogItem() }
                CatalogKind.SERIES -> seriesDao.searchFts(playlistIds, ftsQuery, limit).map { it.toCatalogItem() }
            }
        }
        if (byTitle.isFailure && byFts.isFailure) {
            return@withContext searchItemsLike(kind, playlistIds, normalizedQuery, limit)
        }
        (byTitle.getOrDefault(emptyList()) + byFts.getOrDefault(emptyList()))
            .distinctBy { it.id }
            .take(limit)
    }

    /**
     * Localiza ítems por título exacto normalizado (`TmdbCatalogMatcher`)
     * — consulta indexada acotada a las
     * playlists con VOD activo, sin materializar el catálogo entero para construir un índice.
     */
    suspend fun findItemsByNormalizedName(
        kind: CatalogKind,
        normalizedName: String
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (normalizedName.isBlank()) return@withContext emptyList()
        val structure = getOrBuildStructure(kind)
        val playlistIds = structure.contributions.map { it.playlistId }
        if (playlistIds.isEmpty()) return@withContext emptyList()
        when (kind) {
            CatalogKind.MOVIES -> movieDao.findByNormalizedName(playlistIds, normalizedName).map { it.toCatalogItem() }
            CatalogKind.SERIES -> seriesDao.findByNormalizedName(playlistIds, normalizedName).map { it.toCatalogItem() }
        }
    }

    suspend fun findSimilarItems(
        item: CatalogItem,
        limit: Int = CatalogConstants.SIMILAR_ITEMS_LIMIT
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (item.id.isBlank()) return@withContext emptyList()
        val playlistId = item.playlistId ?: return@withContext emptyList()
        val categoryId = item.categoryId ?: return@withContext emptyList()
        when (item.kind) {
            CatalogKind.MOVIES -> movieDao.findSimilarByCategory(
                playlistId, categoryId, item.id, limit
            ).map { it.toCatalogItem() }
            CatalogKind.SERIES -> seriesDao.findSimilarByCategory(
                playlistId, categoryId, item.id, limit
            ).map { it.toCatalogItem() }
        }
    }

    private suspend fun searchItemsLike(
        kind: CatalogKind,
        playlistIds: List<Long>,
        query: String,
        limit: Int
    ): List<CatalogItem> {
        return when (kind) {
            CatalogKind.MOVIES -> playlistIds.flatMap { id ->
                movieDao.getByCategories(id, emptyList(), limit, 0)
            }.filter { item ->
                // `query` ya viene normalizado: el texto del ítem se normaliza igual antes de comparar.
                SearchTextMatcher.matches(item.name, query) ||
                    SearchTextMatcher.matches(item.plot, query) ||
                    SearchTextMatcher.matches(item.genre, query)
            }.take(limit).map { it.toCatalogItem() }
            CatalogKind.SERIES -> playlistIds.flatMap { id ->
                seriesDao.getByCategories(id, emptyList(), limit, 0)
            }.filter { item ->
                SearchTextMatcher.matches(item.name, query) ||
                    SearchTextMatcher.matches(item.plot, query) ||
                    SearchTextMatcher.matches(item.genre, query)
            }.take(limit).map { it.toCatalogItem() }
        }
    }

    private suspend fun getOrBuildStructure(kind: CatalogKind): CatalogStructure {
        structureCache[kind]?.let { return it }
        val epochBeforeBuild = structureEpoch.get()
        val structure = buildStructure(kind)
        // Si se invalidó el caché mientras buildStructure() estaba en curso (p.ej.
        // el usuario activó/desactivó una lista a mitad de la construcción), esta
        // estructura ya está obsoleta - se devuelve para no bloquear a este
        // llamador, pero NO se escribe en caché, para que la siguiente lectura
        // dispare una reconstrucción con el estado de listas actual en vez de
        // servir silenciosamente datos incompletos.
        if (structureEpoch.get() == epochBeforeBuild) {
            structureCache[kind] = structure
        }
        return structure
    }

    private suspend fun buildStructure(kind: CatalogKind): CatalogStructure {
        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeVod }
        val playlistNames = playlists.associate { it.id to it.name }
        val cacheKey = PlaylistCacheKeyBuilder.build(playlists)
        val contributions = mutableListOf<PlaylistContributionMeta>()

        playlists.forEach { playlist ->
            try {
                val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
                val embeddedCatalog = when (kind) {
                    CatalogKind.MOVIES -> stored.catalog.vod.size
                    CatalogKind.SERIES -> stored.catalog.series.size
                }
                val categoriesStartedAt = CatalogDebugLog.now()
                val availableCategories = availableCategoriesFor(stored, playlist.id, kind)
                val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories, kind)
                CatalogDebugLog.series(
                    "buildStructure kind=$kind playlistId=${playlist.id} lastUpdate=${playlist.lastUpdate} " +
                        "categoriesSource=${if (embeddedCatalog > 0) "selectedCategories.catalog(embedded)" else "categoryDao"} " +
                        "available=${availableCategories.size} selected=${selectedIds.size} " +
                        "durationMs=${CatalogDebugLog.elapsedMs(categoriesStartedAt)}"
                )
                if (selectedIds.isEmpty()) return@forEach
                val displayOrder = when (kind) {
                    CatalogKind.MOVIES -> stored.vodOrder()
                    CatalogKind.SERIES -> stored.seriesOrder()
                }
                val orderedSelectedCategories = orderCategoriesBySavedIds(
                    availableCategories,
                    displayOrder
                ).filter { it.id in selectedIds }
                contributions += PlaylistContributionMeta(
                    playlistId = playlist.id,
                    categories = orderedSelectedCategories,
                    selectedIds = selectedIds
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TramaLog.w(TAG, "Omitiendo lista ${playlist.id} al construir catálogo", e)
            }
        }

        val multiPlaylist = playlists.size >= 2
        val showPlaylistLabels = multiPlaylist &&
            contributions.map { it.playlistId }.toSet().size >= 2
        val categoryMap = linkedMapOf<String, CatalogCategory>()
        val orderedCategoryIds = mutableListOf<String>()

        contributions.forEach { contribution ->
            contribution.categories.forEach { categoryItem ->
                val sourceId = categoryItem.id
                val storageKey = categoryStorageKey(contribution.playlistId, sourceId, multiPlaylist)
                if (storageKey !in orderedCategoryIds) {
                    categoryMap[storageKey] = CatalogCategory(
                        id = storageKey,
                        name = categoryItem.name.ifBlank { sourceId },
                        sourceId = sourceId,
                        playlistId = contribution.playlistId.takeIf { multiPlaylist }
                    )
                    orderedCategoryIds += storageKey
                }
            }
        }

        return CatalogStructure(
            kind = kind,
            cacheKey = cacheKey,
            categories = orderedCategoryIds.mapNotNull { categoryMap[it] },
            playlistNames = playlistNames,
            showPlaylistLabels = showPlaylistLabels,
            useCompositeKeys = multiPlaylist,
            contributions = contributions
        )
    }

    private suspend fun buildSnapshotFromStructure(
        structure: CatalogStructure,
        categoriesToLoad: List<CatalogCategory>,
        itemsPerCategoryLimit: Int
    ): CatalogSnapshot {
        val itemsByCategory = linkedMapOf<String, List<CatalogItem>>()
        categoriesToLoad.forEach { category ->
            val items = loadItemsForCategory(structure, category, itemsPerCategoryLimit)
            if (items.isNotEmpty()) itemsByCategory[category.id] = items
        }
        val allItems = dedupeItems(itemsByCategory.values.flatten(), structure.useCompositeKeys)
            .sortedByDescending { it.sortKey }
        return CatalogSnapshot(
            kind = structure.kind,
            cacheKey = structure.cacheKey,
            categories = structure.categories,
            itemsByCategory = itemsByCategory,
            allItems = allItems,
            playlistNames = structure.playlistNames,
            showPlaylistLabels = structure.showPlaylistLabels
        )
    }

    private suspend fun loadItemsForCategory(
        structure: CatalogStructure,
        category: CatalogCategory,
        limit: Int,
        offset: Int = 0
    ): List<CatalogItem> {
        val playlistId = category.playlistId ?: structure.contributions.firstOrNull()?.playlistId
            ?: return emptyList()
        val queryStartedAt = CatalogDebugLog.now()
        val items = when (structure.kind) {
            CatalogKind.MOVIES -> movieDao.getByCategory(playlistId, category.sourceId, limit, offset)
                .map { it.toCatalogItem() }
            CatalogKind.SERIES -> seriesDao.getByCategory(playlistId, category.sourceId, limit, offset)
                .map { it.toCatalogItem() }
        }
        val queryMs = CatalogDebugLog.elapsedMs(queryStartedAt)
        // Solo consultas lentas: una lectura de 20 filas por índice debería tardar milisegundos.
        // Si aquí aparecen cientos/miles de ms, la lectura estuvo esperando (o compitiendo) con
        // las escrituras de la importación — es la evidencia directa de contención E/S.
        if (queryMs >= SLOW_QUERY_MS) {
            CatalogDebugLog.series(
                "SLOW QUERY getByCategory kind=${structure.kind} playlistId=$playlistId category='${category.sourceId}' " +
                    "rows=${items.size} durationMs=$queryMs"
            )
        }
        return items
    }

    private fun dedupeItems(items: List<CatalogItem>, useCompositeKeys: Boolean): List<CatalogItem> =
        if (useCompositeKeys) items.distinctBy { "${it.playlistId}:${it.id}" }
        else items.distinctBy { it.id }

    private suspend fun availableCategoriesFor(
        stored: StoredCategorySelection,
        playlistId: Long,
        kind: CatalogKind
    ): List<PlaylistCategoryItem> {
        val catalogSection = when (kind) {
            CatalogKind.MOVIES -> stored.catalog.vod
            CatalogKind.SERIES -> stored.catalog.series
        }
        if (catalogSection.isNotEmpty()) return catalogSection
        val categoryKind = when (kind) {
            CatalogKind.MOVIES -> CategoryKind.VOD
            CatalogKind.SERIES -> CategoryKind.SERIES
        }
        return playlistRepository.loadCategoriesForKind(playlistId, categoryKind)
    }

    private fun effectiveSelectedCategoryIds(
        stored: StoredCategorySelection,
        available: List<PlaylistCategoryItem>,
        kind: CatalogKind
    ): Set<String> {
        if (available.isEmpty()) return emptySet()
        val selection = when (kind) {
            CatalogKind.MOVIES -> stored.selection.vod
            CatalogKind.SERIES -> stored.selection.series
        }
        val displayOrder = when (kind) {
            CatalogKind.MOVIES -> stored.displayOrder.vod
            CatalogKind.SERIES -> stored.displayOrder.series
        }
        if (selection.isEmpty() && displayOrder.isEmpty()) return available.map { it.id }.toSet()
        if (selection.isEmpty()) return emptySet()
        val availableIds = available.map { it.id }.toSet()
        return selection.filter { it in availableIds }.toSet()
    }

    private fun categoryStorageKey(playlistId: Long, sourceCategoryId: String, useCompositeKeys: Boolean): String =
        if (useCompositeKeys) "$playlistId:$sourceCategoryId" else sourceCategoryId

    private data class CatalogStructure(
        val kind: CatalogKind,
        val cacheKey: Long,
        val categories: List<CatalogCategory>,
        val playlistNames: Map<Long, String>,
        val showPlaylistLabels: Boolean,
        val useCompositeKeys: Boolean,
        val contributions: List<PlaylistContributionMeta>
    )

    private data class PlaylistContributionMeta(
        val playlistId: Long,
        val categories: List<PlaylistCategoryItem>,
        val selectedIds: Set<String>
    )

    companion object {
        private const val TAG = "CatalogRepository"
        /** Umbral de diagnóstico CATALOG_DEBUG para una consulta paginada de categoría. */
        private const val SLOW_QUERY_MS = 100L
    }
}

object CatalogIngestionConstants {
    const val QUERY_BATCH = 500
}

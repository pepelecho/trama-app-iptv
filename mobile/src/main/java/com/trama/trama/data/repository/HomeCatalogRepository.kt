package com.trama.trama.data.repository

import com.trama.trama.data.model.catalog.CatalogCategory
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.catalog.CatalogSnapshot
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomeCatalogPreview
import com.trama.trama.ui.home.model.HomeCatalogSection
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.min

class HomeCatalogRepository(
    private val catalogRepository: CatalogRepository,
    private val myListRepository: MyListRepository,
    private val watchHistoryRepository: WatchHistoryRepository
) {

    @Volatile
    private var memoryPreview: HomeCatalogPreview? = null

    @Volatile
    private var memorySections: List<HomeCatalogSection>? = null

    @Volatile
    private var movieMetadata: CatalogSnapshot? = null

    @Volatile
    private var seriesMetadata: CatalogSnapshot? = null

    @Volatile
    private var movieCategoryOffset = 0

    @Volatile
    private var seriesCategoryOffset = 0

    @Volatile
    private var sectionsFullyLoaded = false

    fun isSectionsFullyLoaded(): Boolean = sectionsFullyLoaded

    fun peekPreview(): HomeCatalogPreview? = memoryPreview

    fun peekSections(): List<HomeCatalogSection>? = memorySections

    fun hasMoreSections(): Boolean = !sectionsFullyLoaded

    suspend fun loadPreview(): HomeCatalogPreview = withContext(Dispatchers.IO) {
        watchHistoryRepository.warmProgressLookup()
        val myListItems = watchHistoryRepository
            .mergePlaybackProgress(myListRepository.getHomeMyListItems(CatalogConstants.ROW_ITEM_LIMIT))
            .map(HomePosterMapper::fromCatalogItem)
        val continueWatchingItems = watchHistoryRepository
            .getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
            .map(HomePosterMapper::fromContinueWatchingItem)

        memoryPreview?.let { cached ->
            return@withContext cached.copy(
                myList = myListItems,
                continueWatching = continueWatchingItems
            ).also { memoryPreview = it }
        }

        coroutineScope {
            val moviesDeferred = async { loadNovedadesRow(CatalogKind.MOVIES) }
            val seriesDeferred = async { loadNovedadesRow(CatalogKind.SERIES) }
            HomeCatalogPreview(
                newMovies = moviesDeferred.await(),
                newSeries = seriesDeferred.await(),
                continueWatching = continueWatchingItems,
                myList = myListItems
            ).also { memoryPreview = it }
        }
    }

    suspend fun refreshMyListPreview(): HomeCatalogPreview? = withContext(Dispatchers.IO) {
        val current = memoryPreview ?: return@withContext null
        watchHistoryRepository.warmProgressLookup()
        val myListItems = watchHistoryRepository
            .mergePlaybackProgress(myListRepository.getHomeMyListItems(CatalogConstants.ROW_ITEM_LIMIT))
            .map(HomePosterMapper::fromCatalogItem)
        current.copy(myList = myListItems).also { memoryPreview = it }
    }

    suspend fun refreshPlaybackProgressCache() = withContext(Dispatchers.IO) {
        watchHistoryRepository.warmProgressLookup()

        memoryPreview?.let { preview ->
            memoryPreview = preview.copy(
                newMovies = mergeProgressIntoPosterItems(preview.newMovies),
                newSeries = mergeProgressIntoPosterItems(preview.newSeries),
                myList = watchHistoryRepository
                    .mergePlaybackProgress(myListRepository.getHomeMyListItems(CatalogConstants.ROW_ITEM_LIMIT))
                    .map(HomePosterMapper::fromCatalogItem),
                continueWatching = watchHistoryRepository
                    .getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
                    .map(HomePosterMapper::fromContinueWatchingItem)
            )
        }

        memorySections?.let { sections ->
            memorySections = sections.map { section ->
                section.copy(items = mergeProgressIntoPosterItems(section.items))
            }
        }
    }

    private suspend fun mergeProgressIntoPosterItems(
        items: List<com.trama.trama.ui.home.model.HomePosterItem>
    ): List<com.trama.trama.ui.home.model.HomePosterItem> {
        if (items.isEmpty()) return items
        val sources = items.mapNotNull { it.sourceItem }
        if (sources.isEmpty()) return items
        val mergedById = watchHistoryRepository.mergePlaybackProgress(sources).associateBy { it.id }
        return items.map { poster ->
            val source = poster.sourceItem ?: return@map poster
            val updated = mergedById[source.id] ?: source
            val mapped = HomePosterMapper.fromCatalogItem(updated)
            poster.copy(
                progress = mapped.progress,
                sourceItem = updated,
                displayType = mapped.displayType,
                rank = mapped.rank
            )
        }
    }

    suspend fun loadInitialCategorySections(): List<HomeCatalogSection> = withContext(Dispatchers.IO) {
        val loadToken = CatalogLoadSupervisor.captureToken()
        CatalogLoadSupervisor.ensureActive(loadToken)
        if (sectionsFullyLoaded && memorySections != null) {
            return@withContext memorySections!!
        }

        resetSectionPagination()
        ensureMetadataSnapshots(loadToken)

        val movies = movieMetadata ?: return@withContext emptyList()
        val movieEnd = min(INITIAL_SECTIONS_PER_KIND, movies.categories.size)
        val sections = loadSectionsForCategories(movies, 0, movieEnd, loadToken)

        movieCategoryOffset = movieEnd
        updateSectionsFullyLoaded()
        memorySections = sections
        sections
    }

    suspend fun loadNextCategorySectionBatch(): List<HomeCatalogSection> = withContext(Dispatchers.IO) {
        val loadToken = CatalogLoadSupervisor.captureToken()
        CatalogLoadSupervisor.ensureActive(loadToken)
        if (sectionsFullyLoaded) return@withContext emptyList()

        ensureMetadataSnapshots(loadToken)
        val movies = movieMetadata ?: return@withContext emptyList()
        val series = seriesMetadata ?: return@withContext emptyList()

        val newSections = when {
            movieCategoryOffset < movies.categories.size -> {
                val end = min(movieCategoryOffset + SECTION_BATCH_SIZE, movies.categories.size)
                loadSectionsForCategories(movies, movieCategoryOffset, end, loadToken).also {
                    movieCategoryOffset = end
                }
            }
            seriesCategoryOffset < series.categories.size -> {
                val end = min(seriesCategoryOffset + SECTION_BATCH_SIZE, series.categories.size)
                loadSectionsForCategories(series, seriesCategoryOffset, end, loadToken).also {
                    seriesCategoryOffset = end
                }
            }
            else -> emptyList()
        }

        updateSectionsFullyLoaded()
        if (newSections.isNotEmpty()) {
            memorySections = (memorySections ?: emptyList()) + newSections
        }
        newSections
    }

    fun invalidateCache() {
        catalogRepository.invalidateStructureCache()
        memoryPreview = null
        memorySections = null
        resetSectionPagination()
    }

    private fun resetSectionPagination() {
        movieMetadata = null
        seriesMetadata = null
        movieCategoryOffset = 0
        seriesCategoryOffset = 0
        sectionsFullyLoaded = false
    }

    private suspend fun loadNovedadesRow(kind: CatalogKind): List<com.trama.trama.ui.home.model.HomePosterItem> {
        return watchHistoryRepository
            .mergePlaybackProgress(catalogRepository.loadNovedadesItems(kind, CatalogConstants.ROW_ITEM_LIMIT))
            .map(HomePosterMapper::fromCatalogItem)
    }

    private suspend fun ensureMetadataSnapshots(loadToken: Int) {
        if (movieMetadata != null && seriesMetadata != null) return
        coroutineScope {
            val moviesDeferred = async {
                CatalogLoadSupervisor.ensureActive(loadToken)
                catalogRepository.buildMetadataSnapshot(CatalogKind.MOVIES)
            }
            val seriesDeferred = async {
                CatalogLoadSupervisor.ensureActive(loadToken)
                catalogRepository.buildMetadataSnapshot(CatalogKind.SERIES)
            }
            movieMetadata = moviesDeferred.await()
            seriesMetadata = seriesDeferred.await()
        }
    }

    private suspend fun loadSectionsForCategories(
        metadata: CatalogSnapshot,
        fromIndex: Int,
        toIndex: Int,
        loadToken: Int
    ): List<HomeCatalogSection> {
        if (fromIndex >= toIndex) return emptyList()
        val categories = metadata.categories
            .subList(fromIndex, toIndex.coerceAtMost(metadata.categories.size))
        if (categories.isEmpty()) return emptyList()

        val itemsByCategory = catalogRepository.loadLimitedItemsForCategories(
            kind = metadata.kind,
            categories = categories,
            limit = CatalogConstants.ROW_ITEM_LIMIT
        )

        return categories.mapNotNull { category ->
            val rawItems = itemsByCategory[category.id].orEmpty()
            val items = watchHistoryRepository.mergePlaybackProgress(rawItems)
                .map(HomePosterMapper::fromCatalogItem)
            if (items.isEmpty()) return@mapNotNull null
            HomeCatalogSection(
                title = category.name,
                categoryId = category.id,
                kind = metadata.kind,
                items = items,
                playlistId = category.playlistId,
                playlistName = metadata.playlistNameFor(category.playlistId),
                showPlaylistLabel = metadata.showPlaylistLabels
            )
        }
    }

    private fun updateSectionsFullyLoaded() {
        val movies = movieMetadata
        val series = seriesMetadata
        if (movies == null || series == null) return
        sectionsFullyLoaded =
            movieCategoryOffset >= movies.categories.size &&
            seriesCategoryOffset >= series.categories.size
    }

    companion object {
        const val INITIAL_SECTIONS_PER_KIND = 3
        const val SECTION_BATCH_SIZE = 4
    }
}

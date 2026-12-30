package com.trama.trama.ui.catalog

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogCategory
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.CatalogRepository
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.adapter.CatalogCategoryRowsAdapter
import com.trama.trama.ui.catalog.model.CatalogBrowseRow
import com.trama.trama.ui.catalog.model.CatalogSnapshot
import com.trama.trama.ui.catalog.model.novedadesTitle
import com.trama.trama.ui.home.adapter.HomeFeedLoadingFooterAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

class CatalogBrowseCoordinator(
    private val context: Context,
    private val kind: CatalogKind,
    private val listView: RecyclerView,
    private val scope: CoroutineScope,
    private val repository: CatalogRepository,
    private val myListRepository: MyListRepository,
    private val watchHistoryRepository: WatchHistoryRepository
) : CatalogRowsSink {
    private val rowsAdapter = CatalogCategoryRowsAdapter(kind, watchHistoryRepository)
    private val loadingFooterAdapter = HomeFeedLoadingFooterAdapter()
    private val concatAdapter = ConcatAdapter(rowsAdapter, loadingFooterAdapter)
    private var snapshot: CatalogSnapshot? = null
    private var currentCategoryIndex = 0
    private var isLoading = false
    private var isNearBottom = false
    private var scrollListenerAttached = false
    private var batchJob: Job? = null
    private var prefetchJob: Job? = null
    private var refreshJob: Job? = null
    private var destroyed = false

    override fun rowsAreEmpty(): Boolean = rowsAdapter.rowCount() == 0

    init {
        listView.layoutManager = LinearLayoutManager(context)
        listView.adapter = concatAdapter
        listView.setHasFixedSize(true)
        listView.itemAnimator = null
    }

    override fun destroy() {
        destroyed = true
        batchJob?.cancel()
        batchJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        refreshJob?.cancel()
        refreshJob = null
        isLoading = false
        isNearBottom = false
        scrollListenerAttached = false
        listView.clearOnScrollListeners()
        listView.adapter = null
    }

    override fun bind(snapshot: CatalogSnapshot) {
        if (destroyed) return
        scope.launch {
            bindInternal(snapshot)
        }
    }

    override suspend fun bindAndWait(snapshot: CatalogSnapshot) {
        if (destroyed) return
        bindInternal(snapshot)
    }

    private suspend fun bindInternal(snapshot: CatalogSnapshot) {
        val sameCacheKey = this.snapshot?.cacheKey == snapshot.cacheKey && snapshot.cacheKey > 0
        val fullyLoaded = sameCacheKey &&
            currentCategoryIndex >= snapshot.categories.size &&
            rowsAdapter.rowCount() > 0

        this.snapshot = snapshot
        rowsAdapter.showPlaylistLabels = snapshot.showPlaylistLabels
        CatalogSession.update(snapshot)

        if (fullyLoaded) {
            refreshNovedadesRow()
            runOnListView { listView.visibility = View.VISIBLE }
            return
        }

        yield()

        val initialRows = withContext(Dispatchers.IO) {
            buildInitialRows(snapshot)
        }
        if (destroyed) return

        if (initialRows.isNotEmpty()) {
            runOnListView {
                rowsAdapter.setRows(initialRows)
                listView.visibility = View.VISIBLE
            }
            currentCategoryIndex = countLoadedCategories(initialRows, snapshot)
        } else if (!sameCacheKey || rowsAdapter.rowCount() == 0) {
            runOnListView {
                rowsAdapter.setRows(emptyList())
                listView.visibility = if (snapshot.categories.isEmpty()) View.GONE else View.VISIBLE
            }
            currentCategoryIndex = 0
        }

        refreshNovedadesRow()
        attachScrollListener()
        if (currentCategoryIndex < snapshot.categories.size) {
            prefetchCategoryBatches(CatalogConstants.INITIAL_PREFETCH_BATCHES)
        }
    }

    override fun ensureCategoriesLoaded() {
        if (destroyed) return
        val data = snapshot ?: CatalogSession.get(kind) ?: return
        if (currentCategoryIndex < data.categories.size && batchJob?.isActive != true && prefetchJob?.isActive != true) {
            prefetchCategoryBatches(1)
        }
    }

    private suspend fun buildInitialRows(snapshot: CatalogSnapshot): List<CatalogBrowseRow> {
        val rows = mutableListOf<CatalogBrowseRow>()

        val novedades = snapshot.itemsForCategory(CatalogConstants.CATEGORY_NOVEDADES)
        if (novedades.isNotEmpty()) {
            rows += specialRow(
                kind.novedadesTitle(context),
                CatalogConstants.CATEGORY_NOVEDADES,
                watchHistoryRepository.mergePlaybackProgress(
                    novedades.take(CatalogConstants.ROW_ITEM_LIMIT)
                )
            )
        }

        addSpecialRowIfPresent(
            rows = rows,
            title = context.getString(R.string.continue_watching),
            categoryId = CatalogConstants.PLACEHOLDER_CONTINUE,
            items = watchHistoryRepository.getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
                .filter { it.kind == kind }
        )
        addSpecialRowIfPresent(
            rows = rows,
            title = context.getString(R.string.home_my_list),
            categoryId = CatalogConstants.PLACEHOLDER_MY_LIST,
            items = watchHistoryRepository.mergePlaybackProgress(myListRepository.getCatalogItems(kind))
        )

        snapshot.categories
            .take(CatalogConstants.INITIAL_CATEGORY_COUNT)
            .forEach { category ->
                val items = snapshot.itemsByCategory[category.id]
                    ?.take(CatalogConstants.ROW_ITEM_LIMIT)
                    ?: return@forEach
                if (items.isEmpty()) return@forEach
                rows += categoryRow(category, watchHistoryRepository.mergePlaybackProgress(items), snapshot)
            }

        return rows
    }

    private fun addSpecialRowIfPresent(
        rows: MutableList<CatalogBrowseRow>,
        title: String,
        categoryId: String,
        items: List<CatalogItem>
    ) {
        if (items.isNotEmpty()) {
            rows += specialRow(title, categoryId, items.take(CatalogConstants.ROW_ITEM_LIMIT))
        }
    }

    private fun specialRow(
        title: String,
        categoryId: String,
        items: List<CatalogItem>
    ) = CatalogBrowseRow(
        categoryId = categoryId,
        title = title,
        items = items
    )

    private fun categoryRow(
        category: CatalogCategory,
        items: List<CatalogItem>,
        snapshot: CatalogSnapshot
    ) = CatalogBrowseRow(
        categoryId = category.id,
        title = category.name,
        items = items,
        playlistId = category.playlistId,
        playlistName = snapshot.playlistNameFor(category.playlistId)
    )

    private fun countLoadedCategories(
        rows: List<CatalogBrowseRow>,
        snapshot: CatalogSnapshot
    ): Int {
        val loadedIds = rows.map { it.categoryId }.toSet()
        return snapshot.categories.indexOfLast { it.id in loadedIds } + 1
    }

    override fun refreshPlaybackProgress() {
        if (destroyed) return
        scope.launch {
            refreshPlaybackProgressInternal()
        }
    }

    private suspend fun refreshPlaybackProgressInternal() {
        withContext(Dispatchers.IO) {
            watchHistoryRepository.warmProgressLookup()
        }
        val continueItems = withContext(Dispatchers.IO) {
            watchHistoryRepository.getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
                .filter { it.kind == kind }
        }
        val myListItems = withContext(Dispatchers.IO) {
            watchHistoryRepository.mergePlaybackProgress(myListRepository.getCatalogItems(kind))
                .take(CatalogConstants.ROW_ITEM_LIMIT)
        }
        val categoryUpdates = withContext(Dispatchers.IO) {
            rowsAdapter.categoryIds()
                .filter { categoryId ->
                    categoryId != CatalogConstants.PLACEHOLDER_CONTINUE &&
                        categoryId != CatalogConstants.PLACEHOLDER_MY_LIST
                }
                .mapNotNull { categoryId ->
                    val row = rowsAdapter.getRow(categoryId) ?: return@mapNotNull null
                    categoryId to watchHistoryRepository.mergePlaybackProgress(row.items)
                }
        }
        if (destroyed) return
        runOnListView {
            if (continueItems.isEmpty()) {
                rowsAdapter.removeRow(CatalogConstants.PLACEHOLDER_CONTINUE)
            } else if (CatalogConstants.PLACEHOLDER_CONTINUE in rowsAdapter.categoryIds()) {
                rowsAdapter.updateRow(CatalogConstants.PLACEHOLDER_CONTINUE, continueItems)
            } else {
                val insertAfter = rowsAdapter.findRowIndex(CatalogConstants.CATEGORY_NOVEDADES)
                rowsAdapter.insertRowAt(
                    insertAfter + 1,
                    specialRow(
                        context.getString(R.string.continue_watching),
                        CatalogConstants.PLACEHOLDER_CONTINUE,
                        continueItems
                    )
                )
            }

            if (myListItems.isEmpty()) {
                rowsAdapter.removeRow(CatalogConstants.PLACEHOLDER_MY_LIST)
            } else if (CatalogConstants.PLACEHOLDER_MY_LIST in rowsAdapter.categoryIds()) {
                rowsAdapter.updateRow(CatalogConstants.PLACEHOLDER_MY_LIST, myListItems)
            }

            categoryUpdates.forEach { (categoryId, items) ->
                rowsAdapter.updateRow(categoryId, items)
            }
            rowsAdapter.refreshProgressBars()
        }
    }

    override fun refreshMyListRow() {
        if (destroyed) return
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                myListRepository.getCatalogItems(kind)
            }.take(CatalogConstants.ROW_ITEM_LIMIT).let {
                withContext(Dispatchers.IO) { watchHistoryRepository.mergePlaybackProgress(it) }
            }
            if (destroyed) return@launch
            runOnListView {
                if (items.isEmpty()) {
                    rowsAdapter.removeRow(CatalogConstants.PLACEHOLDER_MY_LIST)
                    return@runOnListView
                }
                if (CatalogConstants.PLACEHOLDER_MY_LIST in rowsAdapter.categoryIds()) {
                    rowsAdapter.updateRow(CatalogConstants.PLACEHOLDER_MY_LIST, items)
                } else {
                    val insertAfter = listOf(
                        CatalogConstants.PLACEHOLDER_CONTINUE,
                        CatalogConstants.CATEGORY_NOVEDADES
                    ).map { rowsAdapter.findRowIndex(it) }
                        .filter { it >= 0 }
                        .maxOrNull() ?: -1
                    rowsAdapter.insertRowAt(
                        insertAfter + 1,
                        specialRow(
                            context.getString(R.string.home_my_list),
                            CatalogConstants.PLACEHOLDER_MY_LIST,
                            items
                        )
                    )
                }
            }
        }
    }

    private fun refreshNovedadesRow() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val fresh = snapshot?.itemsForCategory(CatalogConstants.CATEGORY_NOVEDADES)
                .orEmpty()
                .take(CatalogConstants.ROW_ITEM_LIMIT)
            val toShow = watchHistoryRepository.mergePlaybackProgress(fresh)

            if (toShow.isEmpty() || destroyed) return@launch

            runOnListView {
                listView.visibility = View.VISIBLE
                if (CatalogConstants.CATEGORY_NOVEDADES in rowsAdapter.categoryIds()) {
                    rowsAdapter.updateRow(CatalogConstants.CATEGORY_NOVEDADES, toShow)
                } else {
                    rowsAdapter.prependRow(
                        specialRow(kind.novedadesTitle(context), CatalogConstants.CATEGORY_NOVEDADES, toShow)
                    )
                }
            }
        }
    }

    private fun prefetchCategoryBatches(maxBatches: Int) {
        if (destroyed || maxBatches <= 0) return
        val data = snapshot ?: return
        if (currentCategoryIndex >= data.categories.size) return
        if (batchJob?.isActive == true) return

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            repeat(maxBatches) {
                if (destroyed || currentCategoryIndex >= (snapshot?.categories?.size ?: 0)) return@launch
                loadSingleBatch()
                yield()
            }
        }
    }

    private fun loadMoreCategoriesIfNeeded() {
        if (destroyed || !isNearBottom) return
        val data = snapshot ?: return
        if (currentCategoryIndex >= data.categories.size) return
        if (batchJob?.isActive == true) return

        prefetchJob?.cancel()
        batchJob = scope.launch {
            loadSingleBatch()
            yield()
            if (!destroyed) {
                updateLoadingFooter()
            }
        }
    }

    private suspend fun loadSingleBatch() {
        if (destroyed) return
        val data = snapshot ?: return
        if (isLoading || currentCategoryIndex >= data.categories.size) return

        isLoading = true
        updateLoadingFooter()
        try {
            val nextIndex = minOf(
                currentCategoryIndex + CatalogConstants.BATCH_SIZE,
                data.categories.size
            )
            val batch = data.categories.subList(currentCategoryIndex, nextIndex)
            val existingIds = rowsAdapter.categoryIds()
            val pendingCategories = batch.filter { it.id !in existingIds }
            if (pendingCategories.isEmpty()) {
                currentCategoryIndex = nextIndex
                return
            }

            val rows = mutableListOf<CatalogBrowseRow>()
            val fromSnapshot = pendingCategories.mapNotNull { category ->
                data.itemsByCategory[category.id]
                    ?.take(CatalogConstants.ROW_ITEM_LIMIT)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { categoryRow(category, watchHistoryRepository.mergePlaybackProgress(it), data) }
            }
            rows += fromSnapshot

            val loadedFromSnapshot = fromSnapshot.map { it.categoryId }.toSet()
            val stillMissing = pendingCategories.filter { it.id !in loadedFromSnapshot }
            if (stillMissing.isNotEmpty()) {
                val loadedByCategory = withContext(Dispatchers.IO) {
                    repository.loadLimitedItemsForCategories(
                        kind = kind,
                        categories = stillMissing,
                        limit = CatalogConstants.ROW_ITEM_LIMIT
                    )
                }
                for (category in stillMissing) {
                    val items = loadedByCategory[category.id].orEmpty()
                    if (items.isEmpty()) continue
                    rows += categoryRow(
                        category,
                        watchHistoryRepository.mergePlaybackProgress(items),
                        data
                    )
                }
            }

            if (rows.isNotEmpty() && !destroyed) {
                runOnListView {
                    listView.visibility = View.VISIBLE
                    rowsAdapter.appendRows(rows)
                }
            }

            currentCategoryIndex = nextIndex
        } finally {
            isLoading = false
            if (!destroyed) {
                updateLoadingFooter()
            }
        }
    }

    private fun updateNearBottom(recyclerView: RecyclerView) {
        if (destroyed) return
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        val total = concatAdapter.itemCount
        isNearBottom = total > 0 && lastVisible >= total - CatalogConstants.FEED_BOTTOM_THRESHOLD
    }

    private fun updateLoadingFooter() {
        if (destroyed) return
        val data = snapshot
        val hasMore = data != null && currentCategoryIndex < data.categories.size
        val awaitingFirstRows = rowsAdapter.rowCount() == 0
        val show = isLoading && hasMore && (isNearBottom || awaitingFirstRows)
        runOnListView {
            loadingFooterAdapter.setVisible(show)
        }
    }

    private fun attachScrollListener() {
        if (scrollListenerAttached || destroyed) return
        scrollListenerAttached = true
        listView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (destroyed) return
                updateNearBottom(recyclerView)
                updateLoadingFooter()
                if (dy > 0 && isNearBottom) {
                    loadMoreCategoriesIfNeeded()
                }
            }
        })
    }

    private fun runOnListView(block: () -> Unit) {
        if (destroyed) return
        fun executeSafely() {
            if (destroyed || !listView.isAttachedToWindow) return
            try {
                block()
            } catch (_: IllegalStateException) {
            }
        }
        listView.post {
            if (destroyed || !listView.isAttachedToWindow) return@post
            if (listView.isComputingLayout) {
                listView.post { executeSafely() }
            } else {
                executeSafely()
            }
        }
    }
}

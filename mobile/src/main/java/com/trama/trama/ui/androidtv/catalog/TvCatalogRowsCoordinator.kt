package com.trama.trama.ui.androidtv.catalog

import android.content.Context
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.catalog.CatalogSnapshot
import com.trama.trama.data.repository.CatalogRepository
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.androidtv.adapter.TvHomeSection
import com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter
import com.trama.trama.ui.androidtv.decoration.TvHomeRowSpacingDecoration
import com.trama.trama.ui.androidtv.navigation.TvWholeRowLayoutManager
import com.trama.trama.ui.catalog.CatalogRowsSink
import com.trama.trama.ui.catalog.CatalogSession
import com.trama.trama.ui.catalog.model.novedadesTitle
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomePosterItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Equivalente TV de [com.trama.trama.ui.catalog.CatalogBrowseCoordinator]: mismas filas
 * (Novedades, Continuar viendo, Mi lista, categorías paginadas) y las mismas fuentes de datos,
 * pero pintadas como filas horizontales ([TvHomeSection.PosterRow]) en el
 * [TvHomeSectionAdapter] que ya usa [com.trama.trama.ui.androidtv.fragment.TvHomeFragment] (sin
 * Hero ni fila de canales — esas dos filas nunca se envían aquí, así que el adapter las omite
 * solo).
 */
class TvCatalogRowsCoordinator(
    private val context: Context,
    private val kind: CatalogKind,
    private val listView: RecyclerView,
    private val scope: CoroutineScope,
    private val repository: CatalogRepository,
    private val myListRepository: MyListRepository,
    private val watchHistoryRepository: WatchHistoryRepository,
    onNavigateToTop: () -> Unit,
    onNavigateToMenu: () -> Unit,
    /** Se invoca una sola vez, tras la primera carga con datos -- ver
     * [com.trama.trama.ui.androidtv.fragment.TvCatalogFragment.ensureInitialFocus]: cubre el caso
     * en que el catálogo tarda más que los reintentos de foco inicial de
     * [com.trama.trama.ui.androidtv.activity.TvMainActivity] y el foco se queda sin nada que
     * enfocar hasta que el usuario pulsa una tecla. */
    private val onFirstRowsReady: () -> Unit = {}
) : CatalogRowsSink {

    private val adapter = TvHomeSectionAdapter(
        onPlayClick = {},
        onChannelClick = {},
        onNavigateToTop = onNavigateToTop,
        onNavigateToMenu = onNavigateToMenu
    )

    private var snapshot: CatalogSnapshot? = null
    private var currentCategoryIndex = 0
    private val loadedCategoryIds = mutableSetOf<String>()
    private var categoryRows: List<TvHomeSection.PosterRow> = emptyList()
    private var novedadesRow: TvHomeSection.PosterRow? = null
    private var continueRow: TvHomeSection.PosterRow? = null
    private var myListRow: TvHomeSection.PosterRow? = null

    /** Qué filas fijas están realmente en [adapter] ahora mismo, en orden -- lo que
     * [applyFixedRows] usa para calcular inserciones/borrados dirigidos en vez de un
     * `notifyDataSetChanged` que rebindaría (y podría dejar sin foco fiable) TODA la lista. */
    private var submittedFixedKinds: List<FixedRowKind> = emptyList()

    /** Cuántas filas de [categoryRows] (desde el principio) ya están realmente en [adapter] --
     * ver el "else" de [bindInternal]: sin este contador, un `bindAndWait` de sesión cacheada
     * seguido de otro con el snapshot recién construido (mismo cacheKey -- ocurre en
     * [com.trama.trama.ui.catalog.CatalogBrowseHelper.loadInternal] si el primero aún no ha
     * aplicado su `post` cuando se comprueba `adapterIsEmpty()` para el segundo) podía volver a
     * añadir las mismas categorías iniciales por duplicado. */
    private var submittedCategoryRowCount = 0

    private enum class FixedRowKind { NOVEDADES, CONTINUE, MY_LIST }

    private var firstRowsNotified = false
    private var isLoading = false
    private var isNearBottom = false
    private var scrollListenerAttached = false
    private var batchJob: Job? = null
    private var prefetchJob: Job? = null
    private var refreshJob: Job? = null
    private var destroyed = false

    init {
        // Fila enfocada ENTERA (título incluido): al volver arriba la lista recupera su posición
        // inicial en vez de quedarse con el título de la primera fila cortado.
        listView.layoutManager = TvWholeRowLayoutManager(context)
        listView.adapter = adapter
        listView.setHasFixedSize(true)
        listView.itemAnimator = null
        listView.addItemDecoration(
            TvHomeRowSpacingDecoration(context.resources.getDimensionPixelSize(R.dimen.tv_home_row_spacing))
        )
    }

    override fun rowsAreEmpty(): Boolean = !adapter.hasSections()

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
        scope.launch { bindInternal(snapshot) }
    }

    override suspend fun bindAndWait(snapshot: CatalogSnapshot) {
        if (destroyed) return
        bindInternal(snapshot)
    }

    private suspend fun bindInternal(snapshot: CatalogSnapshot) {
        val sameCacheKey = this.snapshot?.cacheKey == snapshot.cacheKey && snapshot.cacheKey > 0
        val fullyLoaded = sameCacheKey &&
            currentCategoryIndex >= snapshot.categories.size &&
            categoryRows.isNotEmpty()

        this.snapshot = snapshot
        CatalogSession.update(snapshot)

        if (fullyLoaded) {
            refreshNovedadesRow()
            return
        }

        yield()

        val initialStartedAt = CatalogDebugLog.now()
        val initial = withContext(Dispatchers.IO) { buildInitialData(snapshot) }
        CatalogDebugLog.series(
            "buildInitialData kind=$kind durationMs=${CatalogDebugLog.elapsedMs(initialStartedAt)} " +
                "categoryRows=${initial.categories.size} novedades=${initial.novedades != null} " +
                "continue=${initial.continueWatching != null} myList=${initial.myList != null} destroyed=$destroyed"
        )
        if (destroyed) return

        novedadesRow = initial.novedades
        continueRow = initial.continueWatching
        myListRow = initial.myList
        categoryRows = initial.categories
        loadedCategoryIds.clear()
        loadedCategoryIds += initial.loadedCategoryIds
        currentCategoryIndex = initial.loadedCategoryCount

        val hasAnyRows = novedadesRow != null || continueRow != null || myListRow != null || categoryRows.isNotEmpty()
        val notifyFirstRowsReady = {
            if (!firstRowsNotified && hasAnyRows) {
                firstRowsNotified = true
                onFirstRowsReady()
            }
        }

        if (submittedFixedKinds.isEmpty() && !adapter.hasSections()) {
            // Primera carga real: nada que preservar todavía, sustitución completa de una vez
            // (más barato que N inserciones dirigidas una a una).
            submittedFixedKinds = currentFixedPairs().map { it.first }
            submittedCategoryRowCount = categoryRows.size
            val rows = listOfNotNull(novedadesRow, continueRow, myListRow) + categoryRows
            runOnListView {
                val submitStartedAt = CatalogDebugLog.now()
                adapter.submitSections(rows)
                CatalogDebugLog.series(
                    "UI UPDATE submitSections(initial) kind=$kind rows=${rows.size} hasAnyRows=$hasAnyRows " +
                        "durationMs=${CatalogDebugLog.elapsedMs(submitStartedAt)}"
                )
                notifyFirstRowsReady()
            }
        } else if (!sameCacheKey) {
            // Catálogo genuinamente distinto (p. ej. tras resincronizar listas) sobre un
            // coordinador que ya tenía datos de otro catálogo: reset visual completo esperable,
            // no hace falta preservar foco de un contenido que ya no existe.
            submittedFixedKinds = currentFixedPairs().map { it.first }
            submittedCategoryRowCount = categoryRows.size
            val rows = listOfNotNull(novedadesRow, continueRow, myListRow) + categoryRows
            runOnListView {
                val submitStartedAt = CatalogDebugLog.now()
                adapter.submitSections(rows)
                CatalogDebugLog.series(
                    "UI UPDATE submitSections(newCacheKey) kind=$kind rows=${rows.size} hasAnyRows=$hasAnyRows " +
                        "durationMs=${CatalogDebugLog.elapsedMs(submitStartedAt)}"
                )
                notifyFirstRowsReady()
            }
        } else {
            // Mismo catálogo, recarga normal (p. ej. rebind al volver a la pantalla, o un segundo
            // bind casi inmediato sobre el mismo cacheKey -- ver comentario de
            // [submittedCategoryRowCount]): preserva el foco -- notificaciones dirigidas para las
            // filas fijas y solo AÑADE las categorías que de verdad falten todavía.
            val toAppend = categoryRows.drop(submittedCategoryRowCount)
            val expectedCount = categoryRows.size
            applyFixedRows {
                if (toAppend.isNotEmpty()) {
                    adapter.appendSections(toAppend)
                    submittedCategoryRowCount = expectedCount
                }
                CatalogDebugLog.series("UI UPDATE applyFixedRows+append kind=$kind appended=${toAppend.size}")
                notifyFirstRowsReady()
            }
        }

        attachScrollListener()
        if (currentCategoryIndex < snapshot.categories.size) {
            prefetchCategoryBatches(CatalogConstants.INITIAL_PREFETCH_BATCHES)
        }
    }

    override fun ensureCategoriesLoaded() {
        if (destroyed) return
        val data = snapshot ?: CatalogSession.get(kind) ?: return
        if (currentCategoryIndex < data.categories.size &&
            batchJob?.isActive != true &&
            prefetchJob?.isActive != true
        ) {
            prefetchCategoryBatches(1)
        }
    }

    private data class InitialData(
        val novedades: TvHomeSection.PosterRow?,
        val continueWatching: TvHomeSection.PosterRow?,
        val myList: TvHomeSection.PosterRow?,
        val categories: List<TvHomeSection.PosterRow>,
        val loadedCategoryIds: Set<String>,
        val loadedCategoryCount: Int
    )

    private suspend fun buildInitialData(snapshot: CatalogSnapshot): InitialData {
        val novedadesItems = watchHistoryRepository.mergePlaybackProgress(
            snapshot.itemsForCategory(CatalogConstants.CATEGORY_NOVEDADES).take(CatalogConstants.ROW_ITEM_LIMIT)
        )
        val novedades = buildPosterRow(
            kind.novedadesTitle(context),
            CatalogConstants.CATEGORY_NOVEDADES,
            novedadesItems
        )

        val continueItems = watchHistoryRepository.getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
            .filter { it.kind == kind }
        val continueWatching = buildPosterRow(
            context.getString(R.string.continue_watching),
            CatalogConstants.PLACEHOLDER_CONTINUE,
            continueItems,
            asContinueWatching = true
        )

        val myListItems = watchHistoryRepository.mergePlaybackProgress(myListRepository.getCatalogItems(kind))
            .take(CatalogConstants.ROW_ITEM_LIMIT)
        val myList = buildPosterRow(
            context.getString(R.string.home_my_list),
            CatalogConstants.PLACEHOLDER_MY_LIST,
            myListItems
        )

        val categories = mutableListOf<TvHomeSection.PosterRow>()
        val loadedIds = mutableSetOf<String>()
        snapshot.categories.take(CatalogConstants.INITIAL_CATEGORY_COUNT).forEach { category ->
            val items = snapshot.itemsByCategory[category.id]?.take(CatalogConstants.ROW_ITEM_LIMIT)
            if (items.isNullOrEmpty()) return@forEach
            val merged = watchHistoryRepository.mergePlaybackProgress(items)
            buildPosterRow(category.name, category.id, merged, playlistId = category.playlistId)?.let {
                categories += it
                loadedIds += category.id
            }
        }
        val loadedCount = snapshot.categories.indexOfLast { it.id in loadedIds } + 1

        return InitialData(novedades, continueWatching, myList, categories, loadedIds, loadedCount)
    }

    private fun buildPosterRow(
        title: String,
        categoryId: String,
        items: List<CatalogItem>,
        playlistId: Long? = null,
        asContinueWatching: Boolean = false
    ): TvHomeSection.PosterRow? {
        if (items.isEmpty()) return null
        val posterItems: List<HomePosterItem> = items.map {
            if (asContinueWatching) HomePosterMapper.fromContinueWatchingItem(it) else HomePosterMapper.fromCatalogItem(it)
        }
        return TvHomeSection.PosterRow(
            title = title,
            items = HomePosterMapper.withMoreTile(posterItems, kind, categoryId, title, playlistId, scopedToKind = true)
        )
    }

    private fun currentFixedPairs(): List<Pair<FixedRowKind, TvHomeSection.PosterRow>> = listOfNotNull(
        novedadesRow?.let { FixedRowKind.NOVEDADES to it },
        continueRow?.let { FixedRowKind.CONTINUE to it },
        myListRow?.let { FixedRowKind.MY_LIST to it }
    )

    /**
     * Aplica el estado actual de las filas fijas (Novedades/Continuar viendo/Mi lista) al
     * [adapter] con inserciones/borrados/cambios dirigidos -- nunca un reenvío completo -- para
     * no tocar la identidad de ninguna otra fila (ni fija ni de categoría). Es la pieza clave
     * para que, p. ej., "Continuar viendo" pueda aparecer por primera vez (al volver de ver algo)
     * sin desenfocar al usuario si ya estaba navegando por la lista: antes, un
     * `notifyDataSetChanged` de golpe invalidaba temporalmente la posición de TODAS las filas
     * adjuntas (incluida la que tenía el foco), y hasta que el usuario tocaba una tecla
     * horizontal (que sí resuelve su fila por búsqueda directa) D-pad ARRIBA se quedaba sin
     * ningún sitio al que subir.
     *
     * [novedadesRow]/[continueRow]/[myListRow] siempre aparecen en este mismo orden relativo
     * cuando están presentes, así que un barrido de dos punteros contra [submittedFixedKinds]
     * (lo que el adapter tiene ahora) basta para encontrar el diff exacto -- no hace falta
     * DiffUtil para solo 3 filas posibles.
     */
    private fun applyFixedRows(onApplied: (() -> Unit)? = null) {
        runOnListView {
            val newPairs = currentFixedPairs()
            val oldKinds = submittedFixedKinds
            var oldIdx = 0
            var pos = 0
            for ((kind, row) in newPairs) {
                while (oldIdx < oldKinds.size && oldKinds[oldIdx] != kind) {
                    adapter.removeSectionAt(pos)
                    oldIdx++
                }
                if (oldIdx < oldKinds.size && oldKinds[oldIdx] == kind) {
                    adapter.updateSectionAt(pos, row)
                    oldIdx++
                } else {
                    adapter.insertSectionAt(pos, row)
                }
                pos++
            }
            while (oldIdx < oldKinds.size) {
                adapter.removeSectionAt(pos)
                oldIdx++
            }
            submittedFixedKinds = newPairs.map { it.first }
            onApplied?.invoke()
        }
    }

    // ---- Continuar viendo / Mi lista / progreso ----

    override fun refreshPlaybackProgress() {
        if (destroyed) return
        scope.launch { refreshPlaybackProgressInternal() }
    }

    private suspend fun refreshPlaybackProgressInternal() {
        withContext(Dispatchers.IO) { watchHistoryRepository.warmProgressLookup() }

        val continueItems = withContext(Dispatchers.IO) {
            watchHistoryRepository.getHomeContinueWatching(CatalogConstants.ROW_ITEM_LIMIT)
                .filter { it.kind == kind }
        }
        val myListItems = withContext(Dispatchers.IO) {
            watchHistoryRepository.mergePlaybackProgress(myListRepository.getCatalogItems(kind))
                .take(CatalogConstants.ROW_ITEM_LIMIT)
        }
        val refreshedCategoryRows = withContext(Dispatchers.IO) { refreshCategoryRowsProgress() }
        if (destroyed) return

        val previousCategoryRows = categoryRows
        continueRow = buildPosterRow(
            context.getString(R.string.continue_watching),
            CatalogConstants.PLACEHOLDER_CONTINUE,
            continueItems,
            asContinueWatching = true
        )
        myListRow = buildPosterRow(context.getString(R.string.home_my_list), CatalogConstants.PLACEHOLDER_MY_LIST, myListItems)
        categoryRows = refreshedCategoryRows

        applyFixedRows {
            // Solo empuja al adapter las filas de categoría cuyo contenido realmente cambió
            // (progreso distinto) -- las demás no se tocan, igual que las filas fijas de arriba.
            val fixedCount = submittedFixedKinds.size
            previousCategoryRows.forEachIndexed { index, old ->
                val updated = refreshedCategoryRows.getOrNull(index) ?: return@forEachIndexed
                if (updated != old) adapter.updateSectionAt(fixedCount + index, updated)
            }
        }
    }

    /** Refresca la barra de progreso de las tarjetas ya cargadas en filas de categoría (no solo
     * la fila "Continuar viendo"), a partir del [HomePosterItem.sourceItem] de cada tarjeta. La
     * tarjeta "más" (sin `sourceItem`) se deja intacta. */
    private suspend fun refreshCategoryRowsProgress(): List<TvHomeSection.PosterRow> {
        if (categoryRows.isEmpty()) return categoryRows
        return categoryRows.map { row ->
            val sourceItems = row.items.mapNotNull { it.sourceItem }
            if (sourceItems.isEmpty()) return@map row
            val mergedById = watchHistoryRepository.mergePlaybackProgress(sourceItems).associateBy { it.id }
            val newItems = row.items.map { poster ->
                val fresh = poster.sourceItem?.let { mergedById[it.id] } ?: return@map poster
                HomePosterMapper.fromCatalogItem(fresh)
            }
            row.copy(items = newItems)
        }
    }

    override fun refreshMyListRow() {
        if (destroyed) return
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                watchHistoryRepository.mergePlaybackProgress(myListRepository.getCatalogItems(kind))
            }.take(CatalogConstants.ROW_ITEM_LIMIT)
            if (destroyed) return@launch
            myListRow = buildPosterRow(context.getString(R.string.home_my_list), CatalogConstants.PLACEHOLDER_MY_LIST, items)
            applyFixedRows()
        }
    }

    private fun refreshNovedadesRow() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val fresh = snapshot?.itemsForCategory(CatalogConstants.CATEGORY_NOVEDADES)
                .orEmpty()
                .take(CatalogConstants.ROW_ITEM_LIMIT)
            val merged = watchHistoryRepository.mergePlaybackProgress(fresh)
            if (merged.isEmpty() || destroyed) return@launch
            novedadesRow = buildPosterRow(kind.novedadesTitle(context), CatalogConstants.CATEGORY_NOVEDADES, merged)
            applyFixedRows()
        }
    }

    // ---- Categorías paginadas ----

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
        batchJob = scope.launch { loadSingleBatch() }
    }

    private suspend fun loadSingleBatch() {
        if (destroyed) return
        val data = snapshot ?: return
        if (isLoading || currentCategoryIndex >= data.categories.size) return

        isLoading = true
        try {
            val nextIndex = minOf(currentCategoryIndex + CatalogConstants.BATCH_SIZE, data.categories.size)
            val batch = data.categories.subList(currentCategoryIndex, nextIndex)
            val pending = batch.filter { it.id !in loadedCategoryIds }
            if (pending.isEmpty()) {
                currentCategoryIndex = nextIndex
                return
            }

            val newRows = mutableListOf<TvHomeSection.PosterRow>()
            val fromSnapshotIds = mutableSetOf<String>()
            pending.forEach { category ->
                val items = data.itemsByCategory[category.id]?.take(CatalogConstants.ROW_ITEM_LIMIT)
                if (items.isNullOrEmpty()) return@forEach
                val merged = watchHistoryRepository.mergePlaybackProgress(items)
                buildPosterRow(category.name, category.id, merged, playlistId = category.playlistId)?.let {
                    newRows += it
                    fromSnapshotIds += category.id
                }
            }

            val stillMissing = pending.filter { it.id !in fromSnapshotIds }
            if (stillMissing.isNotEmpty()) {
                val loadedByCategory = withContext(Dispatchers.IO) {
                    repository.loadLimitedItemsForCategories(
                        kind = kind,
                        categories = stillMissing,
                        limit = CatalogConstants.ROW_ITEM_LIMIT
                    )
                }
                stillMissing.forEach { category ->
                    val items = loadedByCategory[category.id].orEmpty()
                    if (items.isEmpty()) return@forEach
                    val merged = watchHistoryRepository.mergePlaybackProgress(items)
                    buildPosterRow(category.name, category.id, merged, playlistId = category.playlistId)?.let {
                        newRows += it
                    }
                }
            }

            if (newRows.isNotEmpty() && !destroyed) {
                loadedCategoryIds += pending.map { it.id }
                categoryRows = categoryRows + newRows
                val expectedCount = categoryRows.size
                runOnListView {
                    adapter.appendSections(newRows)
                    submittedCategoryRowCount = expectedCount
                    CatalogDebugLog.series("UI UPDATE appendSections(batch) kind=$kind appended=${newRows.size} totalRows=$expectedCount")
                }
            }

            currentCategoryIndex = nextIndex
        } finally {
            isLoading = false
        }
    }

    private fun attachScrollListener() {
        if (scrollListenerAttached || destroyed) return
        scrollListenerAttached = true
        listView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (destroyed) return
                updateNearBottom(recyclerView)
                if (dy > 0 && isNearBottom) {
                    loadMoreCategoriesIfNeeded()
                }
            }
        })
    }

    private fun updateNearBottom(recyclerView: RecyclerView) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        val total = adapter.itemCount
        isNearBottom = total > 0 && lastVisible >= total - CatalogConstants.FEED_BOTTOM_THRESHOLD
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

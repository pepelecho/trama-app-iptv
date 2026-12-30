package com.trama.trama.ui.catalog

import android.os.Bundle
import android.view.View
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.ui.widgets.LoadingDotsView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.TramaApplication
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.ui.catalog.adapter.CatalogGridAdapter
import com.trama.trama.ui.catalog.model.CatalogItem
import com.trama.trama.ui.catalog.model.CatalogKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pantalla "ver más" de una categoría. Para una categoría real de catálogo, nunca mantiene la
 * categoría completa en memoria: cada scroll pide la siguiente página directamente a Room
 * (`CatalogRepository.loadItemsPage`, `LIMIT`/`OFFSET` real).
 * Las tres filas "especiales" (Novedades/Seguir viendo/Mi lista) no son categorías
 * de catálogo — ya vienen acotadas de origen (máx. `NOVEDADES_LIMIT` o el tamaño real de la
 * lista/historial del usuario, nunca miles de ítems) y siguen paginando solo el renderizado
 * sobre esa lista pequeña, sin necesidad de una consulta paginada dedicada.
 */
class CatalogMoreActivity : TramaAppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var gridAdapter: CatalogGridAdapter
    private lateinit var loadingIndicator: LoadingDotsView

    private lateinit var kind: CatalogKind
    private lateinit var categoryId: String
    /** Abierta desde Películas/Series: las filas mixtas (Seguir viendo) se acotan a [kind]. Desde Inicio, todo junto. */
    private var scopedToKind = false

    /** Solo para las filas especiales — ver KDoc de la clase. */
    private var boundedItems: List<CatalogItem>? = null
    private var boundedDisplayedCount = 0

    /** Solo para una categoría real de catálogo. */
    private var pageOffset = 0
    private var hasMorePages = true

    private var isLoadingPage = false

    private val catalogRepository by lazy {
        TramaApplication.from(this).container.catalogRepository
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_catalog_more)

        kind = CatalogKind.valueOf(intent.getStringExtra(CatalogConstants.EXTRA_KIND) ?: CatalogKind.MOVIES.name)
        categoryId = intent.getStringExtra(CatalogConstants.EXTRA_CATEGORY_ID) ?: CatalogConstants.CATEGORY_NOVEDADES
        scopedToKind = intent.getBooleanExtra(CatalogConstants.EXTRA_SCOPED_TO_KIND, false)
        val categoryName = intent.getStringExtra(CatalogConstants.EXTRA_CATEGORY_NAME).orEmpty()
        val playlistId = intent.getLongExtra(CatalogConstants.EXTRA_PLAYLIST_ID, -1L).takeIf { it > 0L }

        loadingIndicator = findViewById(R.id.loadingIndicator)
        recyclerView = findViewById(R.id.gridRecyclerView)
        val snapshot = CatalogSession.get(kind)
        CatalogCategoryHeaderBinder.bind(
            header = findViewById(R.id.categoryHeader),
            categoryTitle = categoryName,
            playlistName = snapshot?.playlistNameFor(playlistId),
            showPlaylistLabel = snapshot?.showPlaylistLabels == true,
            style = CatalogCategoryHeaderBinder.Style.TOOLBAR
        )
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        gridAdapter = CatalogGridAdapter()
        recyclerView.layoutManager = GridLayoutManager(this, 2)
        recyclerView.adapter = gridAdapter
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = null

        loadCategoryItems()
        setupScrollListener()
        observeUserContentChanges()
    }

    /**
     * "Mi lista" e "Historial" (Seguir viendo) cambian mientras esta pantalla sigue abierta: lo
     * normal es quitar el título desde su ficha, que queda encima. Se escucha el aviso del
     * repositorio con el ámbito de la actividad (no ligado a STARTED, porque el cambio llega con
     * la pantalla tapada) para que al volver la rejilla ya esté al día.
     */
    private fun observeUserContentChanges() {
        val container = TramaApplication.from(this).container
        val changes = when (categoryId) {
            CatalogConstants.PLACEHOLDER_CONTINUE -> container.watchHistoryRepository.changes()
            CatalogConstants.PLACEHOLDER_MY_LIST -> container.myListRepository.changes()
            else -> return
        }
        lifecycleScope.launch {
            changes.collect { refreshBoundedItems() }
        }
    }

    /** Recarga la fila especial en el sitio: sin vaciar la rejilla ni perder el scroll. */
    private suspend fun refreshBoundedItems() {
        // Carga inicial aún en curso: ella misma leerá ya el estado nuevo.
        if (boundedItems == null || isLoadingPage) return
        isLoadingPage = true
        try {
            val fresh = withContext(Dispatchers.IO) { resolveBoundedItems() }
            val shown = maxOf(boundedDisplayedCount, CatalogConstants.GRID_PAGE_SIZE).coerceAtMost(fresh.size)
            boundedItems = fresh
            boundedDisplayedCount = shown
            gridAdapter.updateItems(fresh.take(shown))
        } finally {
            isLoadingPage = false
        }
    }

    private fun isBoundedRow(categoryId: String): Boolean = when (categoryId) {
        CatalogConstants.CATEGORY_NOVEDADES,
        CatalogConstants.PLACEHOLDER_CONTINUE,
        CatalogConstants.PLACEHOLDER_MY_LIST -> true
        else -> false
    }

    private fun loadCategoryItems() {
        showLoading(true)
        pageOffset = 0
        hasMorePages = true
        boundedItems = null
        boundedDisplayedCount = 0

        lifecycleScope.launch {
            gridAdapter.updateItems(emptyList())

            if (isBoundedRow(categoryId)) {
                val fresh = withContext(Dispatchers.IO) { resolveBoundedItems() }
                boundedItems = fresh
                if (fresh.isNotEmpty()) {
                    loadNextBoundedPage()
                }
            } else {
                loadNextCategoryPage()
            }
            showLoading(false)
        }
    }

    private suspend fun resolveBoundedItems(): List<CatalogItem> {
        val container = TramaApplication.from(this).container
        return when (categoryId) {
            CatalogConstants.CATEGORY_NOVEDADES -> catalogRepository.loadNovedadesItems(kind)
            CatalogConstants.PLACEHOLDER_CONTINUE -> container.watchHistoryRepository.getContinueWatchingAll(if (scopedToKind) kind else null)
            // Desde Películas/Series solo ese tipo, como su fila; desde Inicio, las dos mezcladas.
            CatalogConstants.PLACEHOLDER_MY_LIST ->
                if (scopedToKind) container.myListRepository.getCatalogItems(kind)
                else container.myListRepository.getAllCatalogItemsForMore()
            else -> emptyList()
        }
    }

    /** Punto de entrada del scroll listener (no-suspend): lanza la página de categoría si hace falta. */
    private fun loadNextPage() {
        if (isLoadingPage) return
        if (isBoundedRow(categoryId)) {
            loadNextBoundedPage()
        } else {
            lifecycleScope.launch { loadNextCategoryPage() }
        }
    }

    private fun loadNextBoundedPage() {
        val items = boundedItems ?: return
        if (boundedDisplayedCount >= items.size) return
        isLoadingPage = true
        val nextBatch = items.drop(boundedDisplayedCount).take(CatalogConstants.GRID_PAGE_SIZE)
        if (nextBatch.isNotEmpty()) {
            gridAdapter.addItems(nextBatch)
            boundedDisplayedCount += nextBatch.size
        }
        isLoadingPage = false
    }

    private suspend fun loadNextCategoryPage() {
        if (!hasMorePages || isLoadingPage) return
        isLoadingPage = true
        val page = withContext(Dispatchers.IO) {
            catalogRepository.loadItemsPage(
                kind = kind,
                categoryStorageId = categoryId,
                offset = pageOffset,
                limit = CatalogConstants.GRID_PAGE_SIZE
            )
        }
        if (page.items.isNotEmpty()) {
            gridAdapter.addItems(page.items)
            pageOffset += page.items.size
        }
        hasMorePages = page.hasMore
        isLoadingPage = false
    }

    private fun setupScrollListener() {
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                if (dy <= 0) return
                val layoutManager = recyclerView.layoutManager as GridLayoutManager
                if (!isLoadingPage &&
                    layoutManager.childCount + layoutManager.findFirstVisibleItemPosition() >=
                    layoutManager.itemCount - CatalogConstants.GRID_PREFETCH_ITEMS
                ) {
                    loadNextPage()
                }
            }
        })
    }

    private fun showLoading(show: Boolean) {
        if (!loadingIndicator.isAttachedToWindow) return
        loadingIndicator.visibility = if (show) View.VISIBLE else View.GONE
        if (show && gridAdapter.itemCount == 0) {
            recyclerView.visibility = View.INVISIBLE
        } else if (!show) {
            recyclerView.visibility = View.VISIBLE
        }
    }
}

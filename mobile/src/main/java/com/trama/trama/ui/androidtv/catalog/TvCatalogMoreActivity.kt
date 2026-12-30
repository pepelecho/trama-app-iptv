package com.trama.trama.ui.androidtv.catalog

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.androidtv.navigation.TvFocusedRowOnTopGridLayoutManager
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.ui.widgets.LoadingDotsView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Ver más" de una categoría en Android TV. Misma lógica de carga que
 * [com.trama.trama.ui.catalog.CatalogMoreActivity] (páginas Room / filas acotadas), con plantilla
 * landscape y rejilla adaptada al mando.
 */
class TvCatalogMoreActivity : TramaAppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var gridAdapter: TvCatalogGridAdapter
    private lateinit var loadingIndicator: LoadingDotsView

    private lateinit var kind: CatalogKind
    private lateinit var categoryId: String
    /** Abierta desde Películas/Series: las filas mixtas (Seguir viendo) se acotan a [kind]. Desde Inicio, todo junto. */
    private var scopedToKind = false

    private var boundedItems: List<CatalogItem>? = null
    private var boundedDisplayedCount = 0
    private var pageOffset = 0
    private var hasMorePages = true
    private var isLoadingPage = false
    /** ↓ recibido en la última fila cargada, pendiente de aplicar al llegar la página siguiente. */
    private var pendingDownAfterLoad = false
    /** paddingBottom del layout; [updateTailSpace] le suma el hueco mientras queda por cargar. */
    private var baseBottomPaddingPx = 0
    /** Momento (eventTime) del último ↑/↓ aplicado, para espaciar las repeticiones. */
    private var lastHeldMoveAtMs = 0L

    private val catalogRepository by lazy {
        TramaApplication.from(this).container.catalogRepository
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv_catalog_more)

        kind = CatalogKind.valueOf(
            intent.getStringExtra(CatalogConstants.EXTRA_KIND) ?: CatalogKind.MOVIES.name
        )
        categoryId = intent.getStringExtra(CatalogConstants.EXTRA_CATEGORY_ID)
            ?: CatalogConstants.CATEGORY_NOVEDADES
        scopedToKind = intent.getBooleanExtra(CatalogConstants.EXTRA_SCOPED_TO_KIND, false)
        val categoryName = intent.getStringExtra(CatalogConstants.EXTRA_CATEGORY_NAME).orEmpty()

        findViewById<TextView>(R.id.categoryTitle).text = categoryName
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        loadingIndicator = findViewById(R.id.loadingIndicator)
        recyclerView = findViewById(R.id.gridRecyclerView)
        gridAdapter = TvCatalogGridAdapter()
        // Fila enfocada siempre arriba, bajo el título: con el desplazamiento mínimo por defecto la
        // tarjeta quedaba pegada al borde inferior y empujaba la rejilla hacia arriba al navegar.
        recyclerView.layoutManager = TvFocusedRowOnTopGridLayoutManager(this, GRID_SPAN_COUNT)
        recyclerView.adapter = gridAdapter
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = null
        baseBottomPaddingPx = recyclerView.paddingBottom
        recyclerView.doOnLayout { updateTailSpace() }

        loadCategoryItems()
        setupScrollListener()
        observeUserContentChanges()
        // El foco inicial ya lo pide loadCategoryItems() en cuanto hay datos (ver el post() al
        // final de esa función) -- una petición genérica aquí, en paralelo, competía con esa: si
        // ambas llegaban a resolverse (p. ej. con la categoría ya en caché y datos casi
        // instantáneos), el foco se asentaba dos veces sobre la misma tarjeta y el usuario veía
        // el cursor "tironear" hacia la esquina superior en vez de un único asentamiento limpio.
    }

    /**
     * "Mi lista" e "Historial" (Seguir viendo) cambian con esta pantalla abierta: lo normal es
     * quitar el título desde su ficha, que queda encima. Se escucha con el ámbito de la actividad
     * (no ligado a STARTED: el cambio llega con la pantalla tapada) para que al volver la rejilla
     * ya esté al día.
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

    /** Recarga la fila especial en el sitio, conservando scroll y la posición del foco. */
    private suspend fun refreshBoundedItems() {
        // Carga inicial aún en curso: ella misma leerá ya el estado nuevo.
        if (boundedItems == null || isLoadingPage) return
        isLoadingPage = true
        val focusedPosition = recyclerView.focusedChild
            ?.let(recyclerView::getChildAdapterPosition)
            ?: RecyclerView.NO_POSITION
        try {
            val fresh = withContext(Dispatchers.IO) { resolveBoundedItems() }
            val shown = maxOf(boundedDisplayedCount, CatalogConstants.GRID_PAGE_SIZE).coerceAtMost(fresh.size)
            boundedItems = fresh
            boundedDisplayedCount = shown
            gridAdapter.replaceItems(fresh.take(shown))
        } finally {
            isLoadingPage = false
        }
        updateTailSpace()
        if (focusedPosition == RecyclerView.NO_POSITION) return
        // La tarjeta enfocada puede ser justo la eliminada: el foco pasa a la que ocupa su hueco
        // (o a la última), y a "atrás" si la rejilla se quedó vacía.
        recyclerView.post {
            if (recyclerView.focusedChild != null) return@post
            val count = gridAdapter.itemCount
            if (count == 0) {
                findViewById<View>(R.id.backButton).requestFocus()
                return@post
            }
            val target = focusedPosition.coerceAtMost(count - 1)
            recyclerView.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
                ?: recyclerView.scrollToPosition(target)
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
            gridAdapter.clear()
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
            updateTailSpace()
            if (gridAdapter.itemCount > 0) {
                recyclerView.post {
                    recyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    // Margen por delante desde el principio, sin esperar al primer desplazamiento.
                    maybeLoadMore()
                }
            }
        }
    }

    private suspend fun resolveBoundedItems(): List<CatalogItem> {
        val container = TramaApplication.from(this).container
        return when (categoryId) {
            CatalogConstants.CATEGORY_NOVEDADES -> catalogRepository.loadNovedadesItems(kind)
            CatalogConstants.PLACEHOLDER_CONTINUE ->
                container.watchHistoryRepository.getContinueWatchingAll(if (scopedToKind) kind else null)
            // Desde Películas/Series solo ese tipo, como su fila; desde Inicio, las dos mezcladas.
            CatalogConstants.PLACEHOLDER_MY_LIST ->
                if (scopedToKind) container.myListRepository.getCatalogItems(kind)
                else container.myListRepository.getAllCatalogItemsForMore()
            else -> emptyList()
        }
    }

    private fun loadNextPage() {
        if (isLoadingPage) return
        if (isBoundedRow(categoryId)) {
            loadNextBoundedPage()
            onPageLoaded()
        } else {
            lifecycleScope.launch {
                loadNextCategoryPage()
                onPageLoaded()
            }
        }
    }

    private fun hasMoreToLoad(): Boolean =
        if (isBoundedRow(categoryId)) boundedDisplayedCount < (boundedItems?.size ?: 0) else hasMorePages

    /**
     * Mantiene siempre [PREFETCH_ITEMS] elementos cargados por delante de lo visible. Con el margen
     * antiguo (8 elementos, menos de 2 filas) la cruceta mantenida alcanzaba el final de lo cargado
     * antes de que llegara la página: la última fila no podía subir arriba (no hay nada debajo), el
     * contenido se quedaba empujado contra el fondo y, al llegar los datos, la siguiente pulsación
     * subía casi una pantalla de golpe.
     */
    private fun maybeLoadMore() {
        if (isLoadingPage || !hasMoreToLoad()) return
        val layoutManager = recyclerView.layoutManager as? GridLayoutManager ?: return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        val focused = recyclerView.focusedChild?.let(recyclerView::getChildAdapterPosition) ?: RecyclerView.NO_POSITION
        val reference = maxOf(lastVisible, focused)
        if (reference == RecyclerView.NO_POSITION) return
        if (reference >= layoutManager.itemCount - PREFETCH_ITEMS) loadNextPage()
    }

    /** Tras cada página: completa el margen si aún falta y entrega el ↓ que esperaba datos. */
    private fun onPageLoaded() {
        recyclerView.post {
            updateTailSpace()
            deliverPendingDown()
            maybeLoadMore()
        }
    }

    /**
     * Mientras quede contenido por cargar, la rejilla reserva debajo una pantalla de espacio vacío.
     * La fila enfocada se alinea arriba con [TvFocusedRowOnTopGridLayoutManager]; sin este hueco,
     * en la última fila cargada no había nada debajo, el desplazamiento se topaba con el final y el
     * contenido quedaba empujado contra el fondo hasta que llegaba la página (en categorías que se
     * abren por primera vez la lectura en frío de la base de datos tarda más y se notaba mucho).
     * Así la alineación es idéntica tarde lo que tarde la carga. Al cargarse todo, el hueco se
     * retira y el final real de la lista se comporta como siempre.
     */
    private fun updateTailSpace() {
        val viewportHeight = recyclerView.height
        if (viewportHeight <= 0) return
        val extra = if (isLoadingPage || hasMoreToLoad()) viewportHeight else 0
        val target = baseBottomPaddingPx + extra
        if (recyclerView.paddingBottom != target) recyclerView.updatePadding(bottom = target)
    }

    /**
     * ↓ en la última fila cargada mientras viene (o queda) otra página: en vez de perder la
     * pulsación, se guarda ([pendingDownAfterLoad]) y se aplica en cuanto la página llega.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && isFocusOnLastLoadedRow()) {
            if (isLoadingPage || hasMoreToLoad()) {
                pendingDownAfterLoad = true
                if (!isLoadingPage) loadNextPage()
                return true
            }
        }
        val vertical = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_UP
        if (!vertical || event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val held = event.repeatCount > 0
        if (held) {
            // Cruceta mantenida: el mando repite ~20 veces/s, más rápido de lo que la rejilla puede
            // colocar, pintar y desplazar filas. Se avanza a ritmo fijo y el resto se descarta.
            if (event.eventTime - lastHeldMoveAtMs < TvFocusedRowOnTopGridLayoutManager.HELD_KEY_ROW_INTERVAL_MS) return true
            lastHeldMoveAtMs = event.eventTime
        } else {
            lastHeldMoveAtMs = event.eventTime
        }
        val layoutManager = recyclerView.layoutManager as? TvFocusedRowOnTopGridLayoutManager
        layoutManager?.holdingKey = held
        try {
            return super.dispatchKeyEvent(event)
        } finally {
            layoutManager?.holdingKey = false
        }
    }

    private fun isFocusOnLastLoadedRow(): Boolean {
        val focused = recyclerView.focusedChild ?: return false
        val position = recyclerView.getChildAdapterPosition(focused)
        if (position == RecyclerView.NO_POSITION) return false
        val count = gridAdapter.itemCount
        val lastRowStart = (count - 1) / GRID_SPAN_COUNT * GRID_SPAN_COUNT
        return position >= lastRowStart
    }

    private fun deliverPendingDown() {
        if (!pendingDownAfterLoad) return
        pendingDownAfterLoad = false
        if (isFocusOnLastLoadedRow()) return // no llegó nada nuevo
        recyclerView.focusedChild?.focusSearch(View.FOCUS_DOWN)?.requestFocus()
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
                // La primera página, pequeña, para pintar cuanto antes; el resto en bloques mayores:
                // menos lecturas en frío de la base de datos mientras se navega.
                limit = if (pageOffset == 0) CatalogConstants.GRID_PAGE_SIZE else BACKGROUND_PAGE_SIZE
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
                if (dy > 0) maybeLoadMore()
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

    companion object {
        private const val GRID_SPAN_COUNT = 5
        /** Elementos cargados que se mantienen por delante de lo visible/enfocado (12 filas). */
        private const val PREFETCH_ITEMS = CatalogConstants.GRID_PAGE_SIZE * 2
        /** Páginas tras la primera (múltiplo de las 5 columnas: filas completas). */
        private const val BACKGROUND_PAGE_SIZE = 90
    }
}

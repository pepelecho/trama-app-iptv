package com.trama.trama.ui.catalog

import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.MainThreadStallProbe
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.components.NoticeBannerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CatalogBrowseHelper(
    private val fragment: Fragment,
    private val kind: CatalogKind,
    private val listView: RecyclerView,
    private val loadingIndicator: View,
    private val emptyView: View? = null,
    private val emptyMessage: String = "",
    private val accessErrorMessage: String = "",
    /** Construye el destino de las filas ([CatalogRowsSink]) para esta pantalla. Por defecto
     * es la lista vertical de móvil ([CatalogBrowseCoordinator]); TV inyecta aquí su propio
     * coordinador de filas horizontales ([com.trama.trama.ui.androidtv.catalog.TvCatalogRowsCoordinator]),
     * reutilizando el resto de esta clase (carga de snapshot, reintento por OOM, caché de sesión,
     * observadores de Mi lista/historial) sin duplicarlo. */
    private val sinkFactory: (Fragment, CatalogKind, RecyclerView) -> CatalogRowsSink = { f, k, lv ->
        CatalogBrowseCoordinator(
            f.requireContext(),
            k,
            lv,
            f.viewLifecycleOwner.lifecycleScope,
            TramaApplication.from(f.requireContext().applicationContext).container.catalogRepository,
            TramaApplication.from(f.requireContext().applicationContext).container.myListRepository,
            TramaApplication.from(f.requireContext().applicationContext).container.watchHistoryRepository
        )
    }
) {
    private var coordinator: CatalogRowsSink? = null
    private var loadJob: Job? = null
    private var uiActive = false
    private var myListObserverStarted = false
    private var watchHistoryObserverStarted = false

    fun load() {
        loadInternal(force = false)
    }

    fun forceReload() {
        loadInternal(force = true)
    }

    fun destroy() {
        CatalogDebugLog.series("SCREEN DESTROY kind=$kind")
        MainThreadStallProbe.stop(probeOwner)
        uiActive = false
        myListObserverStarted = false
        watchHistoryObserverStarted = false
        loadJob?.cancel()
        loadJob = null
        coordinator?.destroy()
        coordinator = null
        listView.adapter = null
    }

    private val probeOwner: String get() = "CatalogBrowseHelper:$kind"

    fun onResume() {
        if (!canUpdateUi()) return
        coordinator?.refreshPlaybackProgress()
    }

    private fun canUpdateUi(): Boolean {
        return uiActive && fragment.isAdded && fragment.view != null
    }

    private fun appContainer() = TramaApplication.from(
        fragment.requireContext().applicationContext
    ).container

    private fun loadInternal(force: Boolean) {
        if (!fragment.isAdded) return

        CatalogDebugLog.series(
            "load kind=$kind force=$force loadJobActive=${loadJob?.isActive == true} adapterEmpty=${adapterIsEmpty()}"
        )
        if (force) {
            uiActive = false
            loadJob?.cancel()
            loadJob = null
            coordinator?.destroy()
            coordinator = null
        }

        if (loadJob?.isActive == true) return

        uiActive = true
        MainThreadStallProbe.start(probeOwner)
        ensureCoordinator()
        observeMyListChanges()
        observeWatchHistoryChanges()

        val repository = appContainer().catalogRepository
        loadJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
            val loadStartedAt = CatalogDebugLog.now()
            val hasVisibleRows = !adapterIsEmpty()
            if (!hasVisibleRows && canUpdateUi()) {
                listView.visibility = View.INVISIBLE
                setLoadingVisible(true)
                CatalogDebugLog.series("UI state: list INVISIBLE + spinner (waiting first query)")
            }
            if (canUpdateUi()) {
                emptyView?.visibility = View.GONE
            }

            if (!force) {
                CatalogSession.get(kind)
                    ?.takeIf { it.itemsByCategory.isNotEmpty() }
                    ?.let { cachedSession ->
                        if (canUpdateUi()) {
                            CatalogDebugLog.series("session cache HIT kind=$kind categories=${cachedSession.categories.size} -> bind cached")
                            coordinator?.bindAndWait(cachedSession)
                            listView.visibility = View.VISIBLE
                            setLoadingVisible(false)
                        }
                    }
            }

            CatalogDebugLog.series("FIRST QUERY start kind=$kind")
            val queryStartedAt = CatalogDebugLog.now()
            val snapshot = try {
                withContext(Dispatchers.IO) {
                    repository.buildInitialBrowseSnapshot(kind, CatalogConstants.INITIAL_CATEGORY_COUNT)
                }.also {
                    CatalogDebugLog.series(
                        "FIRST QUERY end kind=$kind durationMs=${CatalogDebugLog.elapsedMs(queryStartedAt)} " +
                            "categories=${it.categories.size} items=${it.allItems.size} cacheKey=${it.cacheKey}"
                    )
                }
            } catch (error: OutOfMemoryError) {
                TramaLog.w(TAG, "Memoria insuficiente al cargar catálogo inicial, reintentando con menos categorías", error)
                // El reintento con maxCategories=1 puede volver a fallar (p.ej. si el coste
                // real está en construir la estructura de categorías, no en los ítems) - sin
                // este try/catch propio, un segundo fallo aquí se propagaba sin capturar y
                // mataba la corrutina antes de llegar a setLoadingVisible(false), dejando la
                // pantalla en blanco indefinidamente (visto en catálogos enormes como Cine).
                try {
                    withContext(Dispatchers.IO) {
                        repository.buildInitialBrowseSnapshot(kind, maxCategories = 1)
                    }
                } catch (_: CancellationException) {
                    return@launch
                } catch (retryError: Throwable) {
                    TramaLog.w(TAG, "Segundo fallo al cargar catálogo tras reintentar con 1 categoría", retryError)
                    null
                }
            } catch (_: CancellationException) {
                return@launch
            } catch (error: Exception) {
                TramaLog.w(TAG, "Error al cargar catálogo", error)
                null
            }

            if (!canUpdateUi()) {
                CatalogDebugLog.series("load ABORT after query kind=$kind (ui no longer active) elapsedMs=${CatalogDebugLog.elapsedMs(loadStartedAt)}")
                return@launch
            }

            val coordinator = coordinator ?: return@launch
            val accessError = snapshot == null || (
                snapshot.categories.isEmpty() &&
                    snapshot.allItems.isEmpty() &&
                    hasInaccessibleVodPlaylist()
                )

            if (snapshot == null || (snapshot.categories.isEmpty() && snapshot.allItems.isEmpty())) {
                CatalogDebugLog.series("branch EMPTY kind=$kind accessError=$accessError -> empty message shown (focusable)")
                setLoadingVisible(false)
                if (adapterIsEmpty()) {
                    listView.visibility = View.GONE
                    emptyView?.let { view ->
                        if (view is NoticeBannerView) {
                            view.setMessage(
                                if (accessError && accessErrorMessage.isNotBlank()) {
                                    accessErrorMessage
                                } else {
                                    emptyMessage
                                }
                            )
                        }
                        view.visibility = View.VISIBLE
                    }
                } else {
                    listView.visibility = View.VISIBLE
                    emptyView?.visibility = View.GONE
                }
                return@launch
            }

            val needsFullBind = CatalogSession.needsRefresh(kind, snapshot.cacheKey) || adapterIsEmpty()
            val bindStartedAt = CatalogDebugLog.now()
            if (needsFullBind) {
                coordinator.bindAndWait(snapshot)
            } else {
                CatalogSession.update(snapshot)
                coordinator.ensureCategoriesLoaded()
            }
            CatalogDebugLog.series(
                "BIND done kind=$kind fullBind=$needsFullBind bindMs=${CatalogDebugLog.elapsedMs(bindStartedAt)} " +
                    "categories=${snapshot.categories.size} itemsInSnapshot=${snapshot.allItems.size} " +
                    "rowsEmptyAfterBind=${adapterIsEmpty()}"
            )
            if (snapshot.categories.isNotEmpty() && snapshot.allItems.isEmpty()) {
                CatalogDebugLog.series(
                    "branch BLANK kind=$kind: categories WITHOUT rows -> list VISIBLE but no rows, no spinner, " +
                        "no empty message, nothing focusable (onFirstRowsReady never fires)"
                )
            }

            if (!canUpdateUi()) return@launch
            emptyView?.visibility = View.GONE
            listView.visibility = View.VISIBLE
            setLoadingVisible(false)
            CatalogDebugLog.series(
                "load END kind=$kind totalMs=${CatalogDebugLog.elapsedMs(loadStartedAt)} " +
                    "focus=${fragment.activity?.currentFocus?.javaClass?.simpleName}"
            )
        }
    }

    private fun adapterIsEmpty(): Boolean {
        return coordinator?.rowsAreEmpty() ?: true
    }

    private suspend fun hasInaccessibleVodPlaylist(): Boolean {
        return appContainer().playlistRepository.getEnabledPlaylists()
            .filter { it.includeVod }
            .any { appContainer().playlistRepository.isPlaylistCacheInaccessible(it.id) }
    }

    private fun setLoadingVisible(visible: Boolean) {
        if (!canUpdateUi()) return
        loadingIndicator.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible && adapterIsEmpty()) {
            listView.visibility = View.INVISIBLE
        } else if (!visible) {
            listView.visibility = View.VISIBLE
        }
    }

    private fun observeMyListChanges() {
        if (myListObserverStarted) return
        myListObserverStarted = true
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            appContainer().myListRepository.changes().collect {
                if (canUpdateUi()) {
                    coordinator?.refreshMyListRow()
                }
            }
        }
    }

    private fun observeWatchHistoryChanges() {
        if (watchHistoryObserverStarted) return
        watchHistoryObserverStarted = true
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            appContainer().watchHistoryRepository.changes().collect {
                if (canUpdateUi()) {
                    coordinator?.refreshPlaybackProgress()
                }
            }
        }
    }

    private fun ensureCoordinator() {
        if (coordinator != null) return
        coordinator = sinkFactory(fragment, kind, listView)
    }

    companion object {
        private const val TAG = "CatalogBrowseHelper"
    }
}

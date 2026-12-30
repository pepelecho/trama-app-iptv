package com.trama.trama.ui.androidtv.catalog

import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.catalog.CatalogBrowseHelper
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Configuración TV de la pantalla de Películas/Series — equivalente a
 * [com.trama.trama.ui.catalog.CatalogBrowseFragmentSetup] (móvil), pero inyectando
 * [TvCatalogRowsCoordinator] como destino de las filas en vez de la lista vertical de móvil.
 */
object TvCatalogFragmentSetup {

    fun setup(
        fragment: Fragment,
        kind: CatalogKind,
        listView: RecyclerView,
        loadingIndicator: View,
        emptyView: View,
        emptyMessage: String,
        onNavigateToTop: () -> Unit,
        onNavigateToMenu: () -> Unit,
        onFirstRowsReady: () -> Unit = {}
    ): CatalogBrowseHelper {
        val browseHelper = CatalogBrowseHelper(
            fragment = fragment,
            kind = kind,
            listView = listView,
            loadingIndicator = loadingIndicator,
            emptyView = emptyView,
            emptyMessage = emptyMessage,
            sinkFactory = { f, k, lv ->
                val container = TramaApplication.from(f.requireContext().applicationContext).container
                TvCatalogRowsCoordinator(
                    context = f.requireContext(),
                    kind = k,
                    listView = lv,
                    scope = f.viewLifecycleOwner.lifecycleScope,
                    repository = container.catalogRepository,
                    myListRepository = container.myListRepository,
                    watchHistoryRepository = container.watchHistoryRepository,
                    onNavigateToTop = onNavigateToTop,
                    onNavigateToMenu = onNavigateToMenu,
                    onFirstRowsReady = onFirstRowsReady
                )
            }
        )
        val container = TramaApplication.from(fragment.requireContext()).container
        val invalidator = container.playlistCatalogInvalidator
        CatalogDebugLog.series(
            "SCREEN OPEN kind=$kind revision=${invalidator.currentRevision()} " +
                "initialSyncInProgress=${container.playlistUpdateCoordinator.initialSyncInProgress.value}"
        )
        browseHelper.load()

        fragment.viewLifecycleOwner.lifecycleScope.launch {
            var reloads = 0
            invalidator.revision.drop(1).collect { revision ->
                if (!fragment.isAdded) return@collect
                reloads++
                CatalogDebugLog.series("revision emission #$reloads revision=$revision kind=$kind -> forceReload (adapter destroyed + full reload)")
                browseHelper.forceReload()
            }
        }

        return browseHelper
    }
}

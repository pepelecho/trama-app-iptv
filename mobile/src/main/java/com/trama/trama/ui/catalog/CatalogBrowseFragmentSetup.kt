package com.trama.trama.ui.catalog

import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.TramaApplication
import com.trama.trama.R
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.components.NoticeBannerView
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Configuración compartida para los fragmentos de películas y series del catálogo.
 */
object CatalogBrowseFragmentSetup {

    fun setup(
        fragment: Fragment,
        kind: CatalogKind,
        listView: RecyclerView,
        loadingIndicator: View,
        emptyView: NoticeBannerView,
        emptyMessage: String,
        accessErrorMessage: String = fragment.getString(R.string.playlist_access_error)
    ): CatalogBrowseHelper {
        emptyView.setMessage(emptyMessage)
        val browseHelper = CatalogBrowseHelper(
            fragment = fragment,
            kind = kind,
            listView = listView,
            loadingIndicator = loadingIndicator,
            emptyView = emptyView,
            emptyMessage = emptyMessage,
            accessErrorMessage = accessErrorMessage
        )
        browseHelper.load()

        val container = TramaApplication.from(fragment.requireContext()).container
        val invalidator = container.playlistCatalogInvalidator
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            invalidator.revision.drop(1).collect {
                if (!fragment.isAdded) return@collect
                browseHelper.forceReload()
            }
        }

        return browseHelper
    }
}

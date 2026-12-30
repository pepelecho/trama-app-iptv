package com.trama.trama.ui.androidtv.catalog

import android.content.Context
import android.content.Intent
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.ui.home.model.HomePosterItem

object TvCatalogMoreIntent {

    fun create(
        context: Context,
        kind: CatalogKind,
        categoryId: String,
        categoryName: String,
        playlistId: Long? = null,
        scopedToKind: Boolean = false
    ): Intent {
        return Intent(context, TvCatalogMoreActivity::class.java).apply {
            putExtra(CatalogConstants.EXTRA_SCOPED_TO_KIND, scopedToKind)
            putExtra(CatalogConstants.EXTRA_KIND, kind.name)
            putExtra(CatalogConstants.EXTRA_CATEGORY_ID, categoryId)
            putExtra(CatalogConstants.EXTRA_CATEGORY_NAME, categoryName)
            playlistId?.let { putExtra(CatalogConstants.EXTRA_PLAYLIST_ID, it) }
        }
    }

    fun create(context: Context, moreItem: HomePosterItem): Intent? {
        val kind = moreItem.kind ?: return null
        val categoryId = moreItem.categoryId ?: return null
        val categoryName = moreItem.categoryName ?: return null
        return create(context, kind, categoryId, categoryName, moreItem.playlistId, moreItem.scopedToKind)
    }
}

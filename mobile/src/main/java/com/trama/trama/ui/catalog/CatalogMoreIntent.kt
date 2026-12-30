package com.trama.trama.ui.catalog

import android.content.Context
import android.content.Intent
import com.trama.trama.ui.catalog.model.CatalogConstants
import com.trama.trama.ui.catalog.model.CatalogKind

object CatalogMoreIntent {

    fun create(
        context: Context,
        kind: CatalogKind,
        categoryId: String,
        categoryName: String,
        playlistId: Long? = null,
        scopedToKind: Boolean = false
    ): Intent {
        return Intent(context, CatalogMoreActivity::class.java).apply {
            putExtra(CatalogConstants.EXTRA_SCOPED_TO_KIND, scopedToKind)
            putExtra(CatalogConstants.EXTRA_KIND, kind.name)
            putExtra(CatalogConstants.EXTRA_CATEGORY_ID, categoryId)
            putExtra(CatalogConstants.EXTRA_CATEGORY_NAME, categoryName)
            playlistId?.let { putExtra(CatalogConstants.EXTRA_PLAYLIST_ID, it) }
        }
    }
}

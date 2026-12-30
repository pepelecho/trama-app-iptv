package com.trama.trama.ui.androidtv.catalog

import android.content.Context
import android.content.Intent
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.ui.catalog.CatalogDetailsIntent
import com.trama.trama.ui.catalog.model.CatalogConstants
import com.trama.trama.ui.home.model.HomeCarouselItem
import com.trama.trama.ui.home.model.HomePosterItem

/**
 * Equivalente TV de [CatalogDetailsIntent]: mismos extras (reutiliza sus mismas claves y su
 * [CatalogDetailsIntent.putItem]/[CatalogDetailsIntent.getItem] para el payload serializado),
 * apuntando a [TvCatalogDetailsActivity] en vez de la Activity de detalle de móvil.
 */
object TvCatalogDetailsIntent {

    fun create(context: Context, item: CatalogItem): Intent =
        Intent(context, TvCatalogDetailsActivity::class.java).apply {
            putExtra(CatalogConstants.EXTRA_KIND, item.kind.name)
            putExtra(CatalogConstants.EXTRA_ITEM_ID, item.id)
            item.playlistId?.let { putExtra(CatalogConstants.EXTRA_PLAYLIST_ID, it) }
            CatalogDetailsIntent.putItem(this, item)
        }

    fun create(context: Context, poster: HomePosterItem): Intent? {
        val item = poster.sourceItem ?: poster.toMinimalCatalogItem() ?: return null
        return create(context, item)
    }

    fun create(context: Context, carousel: HomeCarouselItem): Intent? {
        val item = carousel.toMinimalCatalogItem() ?: return null
        return create(context, item)
    }

    private fun HomePosterItem.toMinimalCatalogItem(): CatalogItem? {
        val id = itemId ?: return null
        val catalogKind = kind ?: return null
        return CatalogItem(
            id = id,
            name = title,
            cover = imageUrl.takeIf { it.isNotBlank() },
            kind = catalogKind,
            playlistId = playlistId,
            categoryId = categoryId
        )
    }

    private fun HomeCarouselItem.toMinimalCatalogItem(): CatalogItem? {
        val id = itemId ?: return null
        return CatalogItem(
            id = id,
            name = title,
            cover = imageUrl.takeIf { it.isNotBlank() },
            plot = description,
            kind = kind,
            playlistId = playlistId
        )
    }
}

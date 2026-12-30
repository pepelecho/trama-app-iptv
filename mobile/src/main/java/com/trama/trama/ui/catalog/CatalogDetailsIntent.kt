package com.trama.trama.ui.catalog

import android.content.Intent
import android.os.Build
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.ui.catalog.model.CatalogConstants
import com.trama.trama.ui.home.model.HomeCarouselItem
import com.trama.trama.ui.home.model.HomePosterItem

object CatalogDetailsIntent {

    private const val EXTRA_CATALOG_ITEM = "catalog_item_payload"

    fun putItem(intent: Intent, item: CatalogItem) {
        intent.putExtra(EXTRA_CATALOG_ITEM, item)
    }

    fun getItem(intent: Intent): CatalogItem? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(EXTRA_CATALOG_ITEM, CatalogItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra(EXTRA_CATALOG_ITEM) as? CatalogItem
        }
    }

    fun create(context: android.content.Context, item: CatalogItem): Intent {
        return Intent(context, CatalogDetailsActivity::class.java).apply {
            putExtra(CatalogConstants.EXTRA_KIND, item.kind.name)
            putExtra(CatalogConstants.EXTRA_ITEM_ID, item.id)
            item.playlistId?.let { putExtra(CatalogConstants.EXTRA_PLAYLIST_ID, it) }
            putItem(this, item)
        }
    }

    fun create(context: android.content.Context, poster: HomePosterItem): Intent? {
        val item = poster.sourceItem ?: poster.toMinimalCatalogItem() ?: return null
        return create(context, item)
    }

    fun create(context: android.content.Context, carousel: HomeCarouselItem): Intent? {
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

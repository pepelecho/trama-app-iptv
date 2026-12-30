package com.trama.trama.ui.home

import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.home.model.HomePosterItem

object HomePosterMapper {

    fun fromCatalogItem(item: CatalogItem): HomePosterItem = HomePosterItem(
        title = item.name,
        description = item.plot,
        imageUrl = item.cover.orEmpty(),
        displayType = when {
            item.number > 0 -> HomePosterItem.DisplayType.RANKED
            else -> HomePosterItem.DisplayType.STANDARD
        },
        rank = item.number,
        progress = WatchHistoryRepository.displayProgress(item),
        itemId = item.id,
        kind = item.kind,
        playlistId = item.playlistId,
        sourceItem = item
    )

    fun fromContinueWatchingItem(item: CatalogItem): HomePosterItem {
        val displayProgress = WatchHistoryRepository.displayProgress(item)
        return HomePosterItem(
            title = item.name,
            description = item.plot,
            imageUrl = item.cover.orEmpty(),
            displayType = HomePosterItem.DisplayType.CONTINUE_WATCHING,
            rank = 0,
            progress = displayProgress,
            itemId = item.id,
            kind = item.kind,
            playlistId = item.playlistId,
            sourceItem = item
        )
    }

    fun moreTile(
        kind: CatalogKind,
        categoryId: String,
        categoryName: String,
        playlistId: Long? = null,
        scopedToKind: Boolean = false
    ): HomePosterItem = HomePosterItem(
        title = "",
        description = "",
        imageUrl = "",
        displayType = HomePosterItem.DisplayType.MORE,
        kind = kind,
        categoryId = categoryId,
        categoryName = categoryName,
        playlistId = playlistId,
        scopedToKind = scopedToKind
    )

    fun withMoreTile(
        items: List<HomePosterItem>,
        kind: CatalogKind,
        categoryId: String,
        categoryName: String,
        playlistId: Long? = null,
        scopedToKind: Boolean = false
    ): List<HomePosterItem> {
        if (items.isEmpty()) return emptyList()
        return listOf(moreTile(kind, categoryId, categoryName, playlistId, scopedToKind)) + items
    }
}

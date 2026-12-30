package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsCatalogItem

object SportsCatalogProvider {

    @Volatile
    private var items: List<SportsCatalogItem> = emptyList()

    @Volatile
    private var catalogEnabled: Boolean = true

    fun sportNames(): List<String> = items.map { it.name }

    fun allItems(): List<SportsCatalogItem> = items

    fun isAutocompleteEnabled(): Boolean = catalogEnabled

    fun logoUrl(sportName: String): String? =
        items.firstOrNull { it.name.equals(sportName, ignoreCase = true) }?.logo

    fun update(newItems: List<SportsCatalogItem>, enabled: Boolean) {
        items = newItems
        catalogEnabled = enabled
    }
}

package com.trama.trama.data.model.playlists

import com.trama.trama.core.util.TramaLog
import org.json.JSONArray
import org.json.JSONObject

data class StoredCategorySelection(
    val selection: SelectedCategories,
    val displayOrder: SelectedCategories = SelectedCategories(),
    val catalog: CategoryGroups = CategoryGroups()
) {
    fun liveOrder(): List<String> =
        displayOrder.live.ifEmpty { selection.live }

    fun vodOrder(): List<String> =
        displayOrder.vod.ifEmpty { selection.vod }

    fun seriesOrder(): List<String> =
        displayOrder.series.ifEmpty { selection.series }
}

object SelectedCategoriesCodec {

    private const val TAG = "SelectedCategoriesCodec"
    private const val KEY_LIVE = "live"
    private const val KEY_VOD = "vod"
    private const val KEY_SERIES = "series"
    private const val KEY_LIVE_ORDER = "liveOrder"
    private const val KEY_VOD_ORDER = "vodOrder"
    private const val KEY_SERIES_ORDER = "seriesOrder"
    private const val KEY_LIVE_CATALOG = "liveCatalog"
    private const val KEY_VOD_CATALOG = "vodCatalog"
    private const val KEY_SERIES_CATALOG = "seriesCatalog"
    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"

    fun encode(stored: StoredCategorySelection): String {
        return encode(stored.selection, stored.displayOrder, stored.catalog)
    }

    fun encode(
        selection: SelectedCategories,
        displayOrder: SelectedCategories = SelectedCategories(),
        catalog: CategoryGroups = CategoryGroups()
    ): String {
        return JSONObject().apply {
            put(KEY_LIVE, JSONArray(selection.live))
            put(KEY_VOD, JSONArray(selection.vod))
            put(KEY_SERIES, JSONArray(selection.series))
            if (displayOrder.live.isNotEmpty()) {
                put(KEY_LIVE_ORDER, JSONArray(displayOrder.live))
            }
            if (displayOrder.vod.isNotEmpty()) {
                put(KEY_VOD_ORDER, JSONArray(displayOrder.vod))
            }
            if (displayOrder.series.isNotEmpty()) {
                put(KEY_SERIES_ORDER, JSONArray(displayOrder.series))
            }
            if (catalog.live.isNotEmpty()) {
                put(KEY_LIVE_CATALOG, encodeCatalog(catalog.live))
            }
            if (catalog.vod.isNotEmpty()) {
                put(KEY_VOD_CATALOG, encodeCatalog(catalog.vod))
            }
            if (catalog.series.isNotEmpty()) {
                put(KEY_SERIES_CATALOG, encodeCatalog(catalog.series))
            }
        }.toString()
    }

    fun decode(raw: String?): StoredCategorySelection {
        if (raw.isNullOrBlank()) return StoredCategorySelection(SelectedCategories())
        return try {
            val json = JSONObject(raw)
            StoredCategorySelection(
                selection = SelectedCategories(
                    live = json.optStringArray(KEY_LIVE),
                    vod = json.optStringArray(KEY_VOD),
                    series = json.optStringArray(KEY_SERIES)
                ),
                displayOrder = SelectedCategories(
                    live = json.optStringArray(KEY_LIVE_ORDER),
                    vod = json.optStringArray(KEY_VOD_ORDER),
                    series = json.optStringArray(KEY_SERIES_ORDER)
                ),
                catalog = CategoryGroups(
                    live = json.optCatalogArray(KEY_LIVE_CATALOG),
                    vod = json.optCatalogArray(KEY_VOD_CATALOG),
                    series = json.optCatalogArray(KEY_SERIES_CATALOG)
                )
            )
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudo decodificar selectedCategories", e)
            StoredCategorySelection(SelectedCategories())
        }
    }

    private fun encodeCatalog(items: List<PlaylistCategoryItem>): JSONArray {
        return JSONArray().apply {
            items.forEach { item ->
                put(
                    JSONObject().apply {
                        put(KEY_ID, item.id)
                        put(KEY_NAME, item.name)
                    }
                )
            }
        }
    }

    private fun JSONObject.optStringArray(key: String): List<String> {
        val array = optJSONArray(key) ?: return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val value = array.optString(i)
                if (value.isNotBlank()) add(value)
            }
        }
    }

    private fun JSONObject.optCatalogArray(key: String): List<PlaylistCategoryItem> {
        val array = optJSONArray(key) ?: return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString(KEY_ID).trim()
                val name = item.optString(KEY_NAME).trim()
                if (id.isEmpty() && name.isEmpty()) continue
                add(
                    PlaylistCategoryItem(
                        id = id.ifBlank { name },
                        name = name.ifBlank { id }
                    )
                )
            }
        }
    }
}

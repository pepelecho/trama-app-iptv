package com.trama.trama.data.model.catalog

object CatalogConstants {
    const val CATEGORY_NOVEDADES = "0"
    const val PLACEHOLDER_CONTINUE = "PLACEHOLDER_Seguir viendo"
    const val PLACEHOLDER_MY_LIST = "PLACEHOLDER_Mi lista"
    const val NOVEDADES_LIMIT = 60
    const val ROW_ITEM_LIMIT = 20
    const val BROWSE_CACHE_LIMIT = 25
    const val BATCH_SIZE = 4
    const val INITIAL_CATEGORY_COUNT = 3
    const val FEED_BOTTOM_THRESHOLD = 2
    const val INITIAL_PREFETCH_BATCHES = 3
    const val LIMITED_LOAD_MAX_SCAN_PER_CATEGORY = 800
    const val GRID_PAGE_SIZE = 30
    const val GRID_PREFETCH_ITEMS = 8
    const val SIMILAR_ITEMS_LIMIT = 20

    const val EXTRA_KIND = "CATALOG_KIND"
    const val EXTRA_CATEGORY_NAME = "CATEGORY_NAME"
    const val EXTRA_CATEGORY_ID = "CATEGORY_ID"
    const val EXTRA_ITEM_ID = "ITEM_ID"
    const val EXTRA_PLAYLIST_ID = "PLAYLIST_ID"
    /** Pantalla "Más" abierta desde una sección (Películas/Series): las filas mixtas (Seguir viendo) se acotan a ese tipo. */
    const val EXTRA_SCOPED_TO_KIND = "CATALOG_SCOPED_TO_KIND"
}

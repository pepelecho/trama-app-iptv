package com.trama.trama.data.model.catalog

enum class CatalogKind {
    MOVIES,
    SERIES;

    val cachePrefix: String
        get() = name.lowercase()
}

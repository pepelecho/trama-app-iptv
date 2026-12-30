package com.trama.trama.data.model.playlists

data class AnalyzedSeries(
    val name: String,
    val logo: String? = null,
    val groupTitle: String? = null,
    val listOrder: Int = 0,
    val episodes: List<AnalyzedItem>,
    val extraAttributes: Map<String, String> = emptyMap(),
    /**
     * Identidad resuelta de la serie ([com.trama.trama.data.model.catalog.CatalogIdentity]),
     * calculada en el único sitio que sabe de verdad de dónde viene esta serie (el parseo Xtream
     * o la agrupación M3U) — así `CatalogItemMapper`/`CatalogEntityMappers` la leen tal cual, sin
     * tener que adivinar la fuente ni recalcular con fórmulas que podrían divergir entre sí.
     * Por defecto es `name` para no romper construcciones que no la necesitan (p. ej. tests).
     */
    val identity: String = name
)

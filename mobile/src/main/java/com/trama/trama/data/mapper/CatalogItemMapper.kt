package com.trama.trama.data.mapper

import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogIdentity
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries

/**
 * `null` cuando no hay ninguna identidad fiable ([CatalogIdentity.movieId]) — ver el comentario
 * equivalente en `CatalogEntityMappers.toMovieEntity`, misma fórmula, misma razón.
 */
fun AnalyzedItem.toCatalogItem(playlistId: Long): CatalogItem? {
    val id = CatalogIdentity.movieId(streamId, url) ?: return null
    val extras = extraAttributes
    return CatalogItem(
        id = id,
        name = name,
        cover = logo,
        plot = extras["plot"].orEmpty(),
        streamUrl = url,
        categoryId = categoryId ?: groupTitle,
        sortKey = extras["added"] ?: listOrder.toString().padStart(10, '0'),
        kind = CatalogKind.MOVIES,
        genre = extras["genre"],
        rating = extras["rating"] ?: extras["rating_5based"],
        year = extras["releaseDate"] ?: extras["year"],
        director = extras["director"],
        cast = extras["cast"],
        playlistId = playlistId,
        streamId = streamId,
        backdrop = extras["backdrop_path"] ?: extras["movie_image"],
        containerExtension = extras["container_extension"]
    )
}

fun AnalyzedSeries.toCatalogItem(playlistId: Long): CatalogItem {
    val extras = extraAttributes
    // Valor crudo del proveedor (puede ser null) para el campo streamId — distinto de `identity`
    // (el `id`), que ya trae el fallback resuelto por CatalogIdentity en origen.
    val rawSeriesId = extras["series_id"]?.takeIf { it.isNotBlank() }
    val episodeItems = episodes.map { it.toCatalogEpisode() }
    return CatalogItem(
        id = identity,
        name = name,
        cover = logo ?: episodes.firstOrNull()?.logo,
        plot = extras["plot"].orEmpty(),
        categoryId = extras["category_id"] ?: groupTitle,
        sortKey = extras["last_modified"] ?: listOrder.toString().padStart(10, '0'),
        kind = CatalogKind.SERIES,
        episodes = episodeItems,
        genre = extras["genre"],
        rating = extras["rating"] ?: extras["rating_5based"],
        year = extras["releaseDate"] ?: extras["year"],
        director = extras["director"],
        cast = extras["cast"],
        playlistId = playlistId,
        streamId = rawSeriesId,
        backdrop = extras["backdrop_path"] ?: logo
    )
}

fun AnalyzedItem.toCatalogEpisode(): CatalogEpisode = CatalogEpisode(
    id = streamId?.takeIf { it.isNotBlank() } ?: url?.takeIf { it.isNotBlank() } ?: name,
    code = when {
        episode != null -> "E$episode"
        else -> ""
    },
    title = name,
    imageUrl = logo,
    streamUrl = url,
    season = season,
    episode = episode
)

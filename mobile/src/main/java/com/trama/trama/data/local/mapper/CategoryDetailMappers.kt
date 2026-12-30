package com.trama.trama.data.local.mapper

import com.trama.trama.data.local.entities.CategoryEntity
import com.trama.trama.data.local.entities.SeriesDetailEntity
import com.trama.trama.data.local.entities.VodDetailEntity
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.model.catalog.CatalogEnrichedDetails
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.playlists.PlaylistAnalysisResult
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.XtreamCategory
import org.json.JSONArray
import org.json.JSONObject

fun PlaylistAnalysisResult.toCategoryEntities(playlistId: Long): List<CategoryEntity> {
    return liveCategories.toEntities(playlistId, CategoryKind.LIVE) +
        vodCategories.toEntities(playlistId, CategoryKind.VOD) +
        seriesCategories.toEntities(playlistId, CategoryKind.SERIES)
}

fun List<XtreamCategory>.toEntities(
    playlistId: Long,
    kind: CategoryKind
): List<CategoryEntity> = mapIndexed { index, category ->
    CategoryEntity(
        playlistId = playlistId,
        kind = kind,
        categoryId = category.categoryId,
        categoryName = category.categoryName,
        sortOrder = index
    )
}

fun CategoryEntity.toPlaylistCategoryItem(): PlaylistCategoryItem =
    PlaylistCategoryItem(id = categoryId, name = categoryName)

fun VodDetailEntity.toCatalogEnrichedDetails(): CatalogEnrichedDetails = CatalogEnrichedDetails(
    title = title,
    genre = genre,
    rating = rating,
    year = year,
    duration = duration,
    director = director,
    cast = cast,
    plot = plot,
    backdropUrl = backdropUrl,
    youtubeTrailer = youtubeTrailer,
    streamUrl = streamUrl
)

fun CatalogEnrichedDetails.toVodDetailEntity(
    playlistId: Long,
    streamId: String,
    fetchedAt: Long,
    expiresAt: Long
): VodDetailEntity = VodDetailEntity(
    playlistId = playlistId,
    streamId = streamId,
    title = title,
    genre = genre,
    rating = rating,
    year = year,
    duration = duration,
    director = director,
    cast = cast,
    plot = plot,
    backdropUrl = backdropUrl,
    youtubeTrailer = youtubeTrailer,
    streamUrl = streamUrl,
    fetchedAt = fetchedAt,
    expiresAt = expiresAt
)

fun SeriesDetailEntity.toCatalogEnrichedDetails(): CatalogEnrichedDetails = CatalogEnrichedDetails(
    title = title,
    genre = genre,
    rating = rating,
    year = year,
    director = director,
    cast = cast,
    plot = plot,
    backdropUrl = backdropUrl,
    youtubeTrailer = youtubeTrailer,
    episodes = decodeEpisodes(episodesJson),
    seasonCount = seasonCount
)

fun CatalogEnrichedDetails.toSeriesDetailEntity(
    playlistId: Long,
    seriesId: String,
    fetchedAt: Long,
    expiresAt: Long
): SeriesDetailEntity = SeriesDetailEntity(
    playlistId = playlistId,
    seriesId = seriesId,
    title = title,
    genre = genre,
    rating = rating,
    year = year,
    director = director,
    cast = cast,
    plot = plot,
    backdropUrl = backdropUrl,
    youtubeTrailer = youtubeTrailer,
    seasonCount = seasonCount,
    episodesJson = encodeEpisodes(episodes),
    fetchedAt = fetchedAt,
    expiresAt = expiresAt
)

fun encodeEpisodes(episodes: List<CatalogEpisode>): String {
    val array = JSONArray()
    episodes.forEach { episode ->
        array.put(
            JSONObject().apply {
                put("id", episode.id)
                put("code", episode.code)
                put("title", episode.title)
                put("imageUrl", episode.imageUrl)
                put("streamUrl", episode.streamUrl)
                episode.season?.let { put("season", it) }
                episode.episode?.let { put("episode", it) }
                put("containerExtension", episode.containerExtension)
            }
        )
    }
    return array.toString()
}

/**
 * Devuelve un [ArrayList] real, NUNCA el resultado de `buildList {}`: estos episodios acaban
 * dentro de un `CatalogItem` que viaja por Intent como `Serializable` (ficha -> VodPlayerActivity).
 * El `ListBuilder` de Kotlin se serializa vía `writeReplace()` como `SerializedCollection`, que
 * R8 dejaba sin su constructor sin argumentos en release: `InvalidClassException: no valid
 * constructor` al leer el extra y cierre de la Activity. Mismo criterio que
 * `CatalogItem.decodeEpisodeProgressMap`.
 */
fun decodeEpisodes(json: String): List<CatalogEpisode> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(json)
        ArrayList<CatalogEpisode>(array.length()).apply {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    CatalogEpisode(
                        id = item.optString("id"),
                        code = item.optString("code"),
                        title = item.optString("title"),
                        imageUrl = item.optString("imageUrl").ifBlank { null },
                        streamUrl = item.optString("streamUrl").ifBlank { null },
                        season = if (item.has("season") && !item.isNull("season")) item.getInt("season") else null,
                        episode = if (item.has("episode") && !item.isNull("episode")) item.getInt("episode") else null,
                        containerExtension = item.optString("containerExtension").ifBlank { null }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

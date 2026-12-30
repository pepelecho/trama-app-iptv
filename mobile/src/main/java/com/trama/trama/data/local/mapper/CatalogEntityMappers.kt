package com.trama.trama.data.local.mapper

import com.trama.trama.data.analysis.CatalogTitleNormalizer
import com.trama.trama.data.catalog.CatalogImportMetrics
import com.trama.trama.data.catalog.CatalogMapperMetrics
import com.trama.trama.data.local.entities.ChannelEntity
import com.trama.trama.data.local.entities.EpisodeEntity
import com.trama.trama.data.local.entities.MovieEntity
import com.trama.trama.data.local.entities.SeriesEntity
import com.trama.trama.data.mapper.toCatalogEpisode
import com.trama.trama.data.mapper.toCatalogItem
import com.trama.trama.data.model.catalog.CatalogIdentity
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import org.json.JSONObject

fun AnalyzedItem.toChannelEntity(playlistId: Long): ChannelEntity = ChannelEntity(
    playlistId = playlistId,
    streamId = streamId,
    name = name,
    categoryId = categoryId,
    groupTitle = groupTitle,
    logo = logo,
    url = url,
    tvgId = tvgId,
    tvgName = tvgName,
    listOrder = listOrder,
    catchupType = catchupType,
    catchupDays = catchupDays,
    extraJson = encodeExtras(extraAttributes)
)

/**
 * `null` cuando no hay ninguna identidad fiable ([CatalogIdentity.movieId]): sin `stream_id` ni
 * `url` utilizable no hay forma de reconocer este contenido de forma persistente entre refrescos,
 * así que no se inserta en vez de inventar un id técnico a partir de `name`/`listOrder`.
 */
fun AnalyzedItem.toMovieEntity(playlistId: Long): MovieEntity? {
    val resolvedStreamId = CatalogIdentity.movieId(streamId, url) ?: return null
    val extras = extraAttributes
    val extraJsonStartedAt = CatalogImportMetrics.now()
    // No serializar aquí lo que ya va a vivir en su propia columna (plot/cast pueden ser textos
    // largos; con catálogos de 100.000+ películas esto dominaba mapMs e insertMs — medido en la
    // sesión de diagnóstico de rendimiento de importación). Se reconstruye en
    // MovieEntity.toAnalyzedItem() para los dos consumidores que sí leen extraAttributes
    // (UserSavedContentReconciler, CatalogDetailRepository.resolveLocalSeriesItem) — mismo
    // resultado para ellos, sin duplicar el texto en disco para todos los demás.
    val extraJsonValue = encodeExtras(extras - MOVIE_REDUNDANT_EXTRA_KEYS)
    CatalogMapperMetrics.encodeExtrasMs += CatalogImportMetrics.elapsedMs(extraJsonStartedAt)
    val normalizeStartedAt = CatalogImportMetrics.now()
    val nameNormalizedValue = CatalogTitleNormalizer.normalize(name)
    CatalogMapperMetrics.normalizeMs += CatalogImportMetrics.elapsedMs(normalizeStartedAt)
    return MovieEntity(
        playlistId = playlistId,
        streamId = resolvedStreamId,
        name = name,
        categoryId = categoryId ?: groupTitle,
        cover = logo,
        backdrop = extras["backdrop_path"] ?: extras["movie_image"],
        plot = extras["plot"],
        genre = extras["genre"],
        director = extras["director"],
        cast = extras["cast"],
        rating = extras["rating"] ?: extras["rating_5based"],
        year = extras["releaseDate"] ?: extras["year"],
        duration = extras["duration"],
        added = extras["added"]?.toLongOrNull() ?: listOrder.toLong(),
        listOrder = listOrder,
        streamUrl = url,
        containerExtension = extras["container_extension"],
        extraJson = extraJsonValue,
        nameNormalized = nameNormalizedValue
    )
}

fun AnalyzedSeries.toSeriesEntity(playlistId: Long): SeriesEntity {
    val extras = extraAttributes
    val extraJsonStartedAt = CatalogImportMetrics.now()
    // Ver el comentario equivalente en toMovieEntity: series_id/category_id no hace falta
    // conservarlos aquí porque SeriesEntity.toAnalyzedSeries() ya los reinyecta explícitamente
    // desde sus propias columnas (seriesId/categoryId), independientemente de extraJson.
    val extraJsonValue = encodeExtras(extras - SERIES_REDUNDANT_EXTRA_KEYS)
    CatalogMapperMetrics.encodeExtrasMs += CatalogImportMetrics.elapsedMs(extraJsonStartedAt)
    val normalizeStartedAt = CatalogImportMetrics.now()
    val nameNormalizedValue = CatalogTitleNormalizer.normalize(name)
    CatalogMapperMetrics.normalizeMs += CatalogImportMetrics.elapsedMs(normalizeStartedAt)
    return SeriesEntity(
        playlistId = playlistId,
        seriesId = identity,
        streamId = extras["series_id"],
        name = name,
        categoryId = extras["category_id"] ?: groupTitle,
        cover = logo ?: episodes.firstOrNull()?.logo,
        backdrop = extras["backdrop_path"] ?: logo,
        plot = extras["plot"],
        genre = extras["genre"],
        director = extras["director"],
        cast = extras["cast"],
        rating = extras["rating"] ?: extras["rating_5based"],
        year = extras["releaseDate"] ?: extras["year"],
        added = extras["last_modified"]?.toLongOrNull() ?: extras["added"]?.toLongOrNull() ?: listOrder.toLong(),
        listOrder = listOrder,
        extraJson = extraJsonValue,
        nameNormalized = nameNormalizedValue
    )
}

fun AnalyzedSeries.toEpisodeEntities(playlistId: Long, seriesId: String): List<EpisodeEntity> =
    episodes.map { episode ->
        EpisodeEntity(
            playlistId = playlistId,
            seriesId = seriesId,
            streamId = episode.streamId,
            name = episode.name,
            season = episode.season,
            episode = episode.episode,
            title = episode.name,
            cover = episode.logo,
            url = episode.url,
            listOrder = episode.listOrder
        )
    }

fun MovieEntity.toAnalyzedItem(): AnalyzedItem {
    // decodeExtras(extraJson) ya no trae plot/genre/cast/etc. (ver toMovieEntity): se
    // reconstruyen aquí desde las columnas tipadas para que UserSavedContentReconciler y
    // CatalogDetailRepository sigan viendo exactamente las mismas claves que antes.
    val extras = decodeExtras(extraJson) + reconstructMovieExtras()
    return AnalyzedItem(
        name = name,
        type = com.trama.trama.data.model.playlists.ContentType.MOVIE,
        url = streamUrl,
        groupTitle = categoryId,
        logo = cover,
        streamId = streamId,
        categoryId = categoryId,
        listOrder = listOrder,
        extraAttributes = extras
    )
}

private fun MovieEntity.reconstructMovieExtras(): Map<String, String> = buildMap {
    plot?.let { put("plot", it) }
    genre?.let { put("genre", it) }
    director?.let { put("director", it) }
    cast?.let { put("cast", it) }
    rating?.let { put("rating", it) }
    year?.let { put("releaseDate", it) }
    backdrop?.let { put("backdrop_path", it) }
    containerExtension?.let { put("container_extension", it) }
}

fun SeriesEntity.toAnalyzedSeries(episodes: List<AnalyzedItem> = emptyList()): AnalyzedSeries {
    // Igual que en MovieEntity.toAnalyzedItem: reconstruye lo que toSeriesEntity dejó de
    // serializar. series_id/category_id no hace falta reconstruirlos aquí porque el buildMap de
    // abajo ya los reinyecta explícitamente desde seriesId/categoryId.
    val extras = decodeExtras(extraJson) + reconstructSeriesExtras()
    return AnalyzedSeries(
        name = name,
        logo = cover,
        groupTitle = categoryId,
        listOrder = listOrder,
        episodes = episodes,
        // `seriesId` ya es la identidad resuelta (CatalogIdentity, aplicada al importar) —
        // reconstruir desde Room no debe recalcular nada, solo reutilizarla tal cual.
        identity = seriesId,
        extraAttributes = buildMap {
            putAll(extras)
            put("series_id", seriesId)
            categoryId?.let { put("category_id", it) }
            streamId?.let { put("stream_id", it) }
        }
    )
}

private fun SeriesEntity.reconstructSeriesExtras(): Map<String, String> = buildMap {
    plot?.let { put("plot", it) }
    genre?.let { put("genre", it) }
    director?.let { put("director", it) }
    cast?.let { put("cast", it) }
    rating?.let { put("rating", it) }
    year?.let { put("releaseDate", it) }
    backdrop?.let { put("backdrop_path", it) }
}

fun ChannelEntity.toAnalyzedItem(): AnalyzedItem {
    val extras = decodeExtras(extraJson)
    return AnalyzedItem(
        name = name,
        type = com.trama.trama.data.model.playlists.ContentType.LIVE,
        url = url,
        tvgName = tvgName,
        tvgId = tvgId,
        groupTitle = groupTitle,
        logo = logo,
        streamId = streamId,
        categoryId = categoryId,
        listOrder = listOrder,
        catchupType = catchupType,
        catchupDays = catchupDays,
        extraAttributes = extras
    )
}

fun MovieEntity.toCatalogItem(): CatalogItem = CatalogItem(
    id = streamId,
    name = name,
    cover = cover,
    plot = plot.orEmpty(),
    streamUrl = streamUrl,
    categoryId = categoryId,
    sortKey = added.toString().padStart(12, '0'),
    kind = CatalogKind.MOVIES,
    genre = genre,
    rating = rating,
    year = year,
    director = director,
    cast = cast,
    playlistId = playlistId,
    streamId = streamId,
    backdrop = backdrop,
    containerExtension = containerExtension,
    duration = duration
)

fun SeriesEntity.toCatalogItem(episodes: List<EpisodeEntity> = emptyList()): CatalogItem = CatalogItem(
    id = seriesId,
    name = name,
    cover = cover,
    plot = plot.orEmpty(),
    categoryId = categoryId,
    sortKey = added.toString().padStart(12, '0'),
    kind = CatalogKind.SERIES,
    episodes = episodes.map { it.toCatalogEpisode() },
    genre = genre,
    rating = rating,
    year = year,
    director = director,
    cast = cast,
    playlistId = playlistId,
    streamId = streamId ?: seriesId,
    backdrop = backdrop
)

fun EpisodeEntity.toCatalogEpisode() = com.trama.trama.data.model.catalog.CatalogEpisode(
    id = streamId?.takeIf { it.isNotBlank() } ?: url?.takeIf { it.isNotBlank() } ?: name,
    code = episode?.let { "E$it" }.orEmpty(),
    title = title ?: name,
    imageUrl = cover,
    streamUrl = url,
    season = season,
    episode = episode
)

/**
 * Claves que [AnalyzedItem.toMovieEntity] ya promueve a columna propia de [MovieEntity] — no
 * hace falta volver a guardarlas dentro de `extraJson`. `MovieEntity.reconstructMovieExtras()`
 * las repone al leer, para los dos consumidores que sí esperan encontrarlas en
 * `extraAttributes` (auditoría completa en la sesión de diagnóstico de rendimiento de
 * importación: `UserSavedContentReconciler`, `CatalogDetailRepository.resolveLocalSeriesItem`).
 * `added` se deja fuera a propósito: su ausencia original cambia el `sortKey` de fallback en
 * `CatalogItemMapper` (usa `listOrder` con un padding distinto), así que reconstruirlo sin más
 * información podría alterar ese orden — no es una clave de texto largo, así que no aporta
 * ahorro real dejarla fuera.
 */
private val MOVIE_REDUNDANT_EXTRA_KEYS = setOf(
    "plot", "genre", "director", "cast", "rating", "rating_5based",
    "releaseDate", "year", "backdrop_path", "movie_image", "container_extension"
)

/** Ver [MOVIE_REDUNDANT_EXTRA_KEYS]. `series_id`/`category_id` no están aquí porque
 * [SeriesEntity.toAnalyzedSeries] ya las reinyecta explícitamente sin pasar por `extraJson`. */
private val SERIES_REDUNDANT_EXTRA_KEYS = setOf(
    "plot", "genre", "director", "cast", "rating", "rating_5based", "releaseDate", "year", "backdrop_path"
)

private fun encodeExtras(extras: Map<String, String>): String? {
    if (extras.isEmpty()) return null
    return JSONObject(extras as Map<*, *>).toString()
}

private fun decodeExtras(json: String?): Map<String, String> {
    if (json.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(json)
        buildMap {
            obj.keys().forEach { key ->
                put(key, obj.optString(key))
            }
        }
    }.getOrDefault(emptyMap())
}

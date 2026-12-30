package com.trama.trama.data.repository

import com.trama.trama.data.analysis.CatalogTitleNormalizer
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.tmdb.TmdbMovie
import com.trama.trama.data.model.tmdb.TmdbTvShow
import com.trama.trama.data.remote.tmdb.TmdbApiClient
import com.trama.trama.ui.home.model.HomePosterItem

/**
 * Enlaza los ~[TmdbApiClient.TOP_LIMIT] títulos de moda de TMDB con el catálogo local por
 * título exacto normalizado. Antes construía un índice del catálogo ENTERO (todas las
 * películas y todas las series, vía `CatalogRepository.forEachCatalogItem`) para resolver un
 * puñado de títulos — con 50.000 películas/series eso materializaba el catálogo completo en
 * memoria de forma permanente. Ahora cada
 * título se busca con una consulta Room indexada (`nameNormalized`), sin construir ningún
 * índice propio.
 */
class TmdbCatalogMatcher(
    private val catalogRepository: CatalogRepository
) {

    suspend fun enrich(
        content: HomeTmdbContent,
        movies: List<TmdbMovie>,
        tv: List<TmdbTvShow>,
        matchingMovies: List<TmdbMovie> = movies,
        matchingTv: List<TmdbTvShow> = tv
    ): HomeTmdbContent {
        if (!content.enabled) return content

        val rankedMovies = movies.sortedByDescending { it.popularity }.take(TmdbApiClient.TOP_LIMIT)
        val rankedTv = tv.sortedByDescending { it.popularity }.take(TmdbApiClient.TOP_LIMIT)
        val matchingMovieById = matchingMovies.associateBy { it.id }
        val matchingTvById = matchingTv.associateBy { it.id }

        return content.copy(
            topMovies = content.topMovies.mapIndexed { index, poster ->
                val display = rankedMovies.getOrNull(index) ?: return@mapIndexed poster
                val matching = matchingMovieById[display.id]
                linkPoster(
                    poster = poster,
                    titles = titlesForMovie(display, matching),
                    year = matching?.releaseYear ?: display.releaseYear,
                    kind = CatalogKind.MOVIES
                )
            },
            topSeries = content.topSeries.mapIndexed { index, poster ->
                val display = rankedTv.getOrNull(index) ?: return@mapIndexed poster
                val matching = matchingTvById[display.id]
                linkPoster(
                    poster = poster,
                    titles = titlesForTvShow(display, matching),
                    year = matching?.firstAirYear ?: display.firstAirYear,
                    kind = CatalogKind.SERIES
                )
            }
        )
    }

    private suspend fun linkPoster(
        poster: HomePosterItem,
        titles: List<String>,
        year: Int?,
        kind: CatalogKind
    ): HomePosterItem {
        val match = findMatch(titles, year, kind) ?: return poster.copy(catalogUnavailable = true)
        return poster.copy(
            itemId = match.id,
            kind = match.kind,
            playlistId = match.playlistId,
            sourceItem = match,
            catalogUnavailable = false
        )
    }

    private suspend fun findMatch(
        titles: List<String>,
        year: Int?,
        kind: CatalogKind
    ): CatalogItem? {
        val normalizedTitles = titles.asSequence()
            .map { CatalogTitleNormalizer.normalize(it) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

        val seenKeys = mutableSetOf<String>()
        val candidates = mutableListOf<CatalogItem>()
        for (normalized in normalizedTitles) {
            catalogRepository.findItemsByNormalizedName(kind, normalized).forEach { item ->
                if (seenKeys.add("${item.playlistId ?: 0L}:${item.id}")) {
                    candidates += item
                }
            }
        }

        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        if (year != null) {
            val yearMatches = candidates.filter { catalogYear(it) == year }
            // Año coincide con un único candidato: desambigua de verdad. Si sigue habiendo
            // varios (o ninguno), año no basta y NO se adivina — dos versiones físicas
            // distintas de la misma película (mismo título tras normalizar, año igual o
            // desconocido) no deben enlazarse a ciegas: se prefiere no enlazar el póster de
            // Inicio a arriesgarse a que reproduzca/muestre progreso de la otra versión.
            if (yearMatches.size == 1) return yearMatches.first()
            return null
        }
        return null
    }

    private fun catalogYear(item: CatalogItem): Int? =
        item.year?.trim()?.take(4)?.toIntOrNull()
            ?: CatalogTitleNormalizer.extractYear(item.name)

    private fun titlesForMovie(display: TmdbMovie, matching: TmdbMovie?): List<String> =
        listOfNotNull(
            matching?.title,
            matching?.originalTitle,
            display.title,
            display.originalTitle
        ).filter { it.isNotBlank() }.distinct()

    private fun titlesForTvShow(display: TmdbTvShow, matching: TmdbTvShow?): List<String> =
        listOfNotNull(
            matching?.name,
            matching?.originalName,
            display.name,
            display.originalName
        ).filter { it.isNotBlank() }.distinct()
}

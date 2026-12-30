package com.trama.trama.data.repository

import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.cache.HomeTmdbDailyCache
import com.trama.trama.data.model.tmdb.TmdbFeedResponse
import com.trama.trama.data.model.tmdb.TmdbImageUrl
import com.trama.trama.data.model.tmdb.TmdbMovie
import com.trama.trama.data.model.tmdb.TmdbTvShow
import com.trama.trama.data.remote.tmdb.TmdbApiClient
import com.trama.trama.data.remote.tmdb.TmdbApiUrls
import com.trama.trama.ui.home.model.HomePosterItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HomeTmdbContent(
    val enabled: Boolean,
    val topMovies: List<HomePosterItem>,
    val topSeries: List<HomePosterItem>
)

class HomeTmdbRepository(
    private val catalogMatcher: TmdbCatalogMatcher,
    private val dailyCache: HomeTmdbDailyCache,
    private val apiClient: TmdbApiClient = TmdbApiClient()
) {

    @Volatile
    private var memoryLanguageCode: String? = null

    @Volatile
    private var memoryCached: HomeTmdbContent? = null

    /** Lectura síncrona para mostrar la sección al instante si hay caché del día. */
    fun peekCached(): HomeTmdbContent? {
        val languageCode = AppLocale.sessionLanguageCode()
        return cachedForToday(languageCode)?.takeIf { it.enabled }
    }

    suspend fun loadTopContent(): HomeTmdbContent = withContext(Dispatchers.IO) {
        val languageCode = AppLocale.sessionLanguageCode()

        val content = runCatching {
            val feed = dailyCache.readFeed(languageCode)
                ?: apiClient.fetchFeed(TmdbApiUrls.feedUrlFor(languageCode))
                    .also { dailyCache.writeFeed(languageCode, it) }
            buildContent(feed)
        }.getOrElse { error ->
            TramaLog.w(TAG, "Error al cargar contenido TMDB ($languageCode)", error)
            HomeTmdbContent(enabled = false, topMovies = emptyList(), topSeries = emptyList())
        }

        persist(languageCode, content)
        content
    }

    /** Invalida enlaces con el catálogo; conserva la caché del feed TMDB del día. */
    fun invalidateCache() {
        val languageCode = AppLocale.sessionLanguageCode()
        memoryLanguageCode = null
        memoryCached = null
        dailyCache.clearEnriched(languageCode)
    }

    private fun cachedForToday(languageCode: String): HomeTmdbContent? {
        if (memoryLanguageCode == languageCode && memoryCached != null) {
            return memoryCached
        }
        return dailyCache.readEnriched(languageCode)?.also {
            memoryLanguageCode = languageCode
            memoryCached = it
        }
    }

    private suspend fun buildContent(feed: TmdbFeedResponse): HomeTmdbContent {
        if (!feed.enabled) {
            return HomeTmdbContent(enabled = false, topMovies = emptyList(), topSeries = emptyList())
        }
        val matchingFeed = if (TmdbApiUrls.catalogMatchLanguage() == AppLocale.sessionLanguageCode()) {
            feed
        } else {
            loadCatalogMatchingFeed()
        }
        val baseContent = HomeTmdbContent(
            enabled = true,
            topMovies = feed.movies.toRankedMovies(),
            topSeries = feed.tv.toRankedSeries()
        )
        return catalogMatcher.enrich(
            content = baseContent,
            movies = feed.movies,
            tv = feed.tv,
            matchingMovies = matchingFeed.movies,
            matchingTv = matchingFeed.tv
        )
    }

    private suspend fun loadCatalogMatchingFeed(): TmdbFeedResponse {
        val matchLanguage = TmdbApiUrls.catalogMatchLanguage()
        return dailyCache.readFeed(matchLanguage)
            ?: apiClient.fetchFeed(TmdbApiUrls.feedUrlFor(matchLanguage))
                .also { dailyCache.writeFeed(matchLanguage, it) }
    }

    private fun persist(languageCode: String, content: HomeTmdbContent) {
        memoryLanguageCode = languageCode
        memoryCached = content
        dailyCache.writeEnriched(languageCode, content)
    }

    private fun mapMovie(movie: TmdbMovie, rank: Int): HomePosterItem =
        HomePosterItem(
            title = movie.title,
            description = movie.overview,
            imageUrl = TmdbImageUrl.poster(movie.posterPath),
            displayType = HomePosterItem.DisplayType.RANKED,
            rank = rank
        )

    private fun mapTvShow(show: TmdbTvShow, rank: Int): HomePosterItem =
        HomePosterItem(
            title = show.name,
            description = show.overview,
            imageUrl = TmdbImageUrl.poster(show.posterPath),
            displayType = HomePosterItem.DisplayType.RANKED,
            rank = rank
        )

    private fun List<TmdbMovie>.toRankedMovies(): List<HomePosterItem> =
        sortedByDescending { it.popularity }
            .take(TmdbApiClient.TOP_LIMIT)
            .mapIndexed { index, movie -> mapMovie(movie, index + 1) }

    private fun List<TmdbTvShow>.toRankedSeries(): List<HomePosterItem> =
        sortedByDescending { it.popularity }
            .take(TmdbApiClient.TOP_LIMIT)
            .mapIndexed { index, show -> mapTvShow(show, index + 1) }

    companion object {
        private const val TAG = "HomeTmdbRepository"
    }
}

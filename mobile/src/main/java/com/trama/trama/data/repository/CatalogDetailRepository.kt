package com.trama.trama.data.repository

import com.trama.trama.data.local.dao.SeriesDetailDao
import com.trama.trama.data.local.dao.VodDetailDao
import com.trama.trama.data.local.mapper.toCatalogEnrichedDetails
import com.trama.trama.data.local.mapper.toSeriesDetailEntity
import com.trama.trama.data.local.mapper.toVodDetailEntity
import com.trama.trama.data.mapper.toCatalogItem
import com.trama.trama.core.util.TextFormatter
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.catalog.CatalogEnrichedDetails
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.remote.xtream.XtreamApiClient
import com.trama.trama.data.remote.xtream.XtreamStreamUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Enriquece metadatos y URLs de reproducción de ítems del catálogo vía playlist local. */
class CatalogDetailRepository(
    private val playlistRepository: PlaylistRepository,
    private val vodDetailDao: VodDetailDao,
    private val seriesDetailDao: SeriesDetailDao,
    private val xtreamApiClient: XtreamApiClient = XtreamApiClient()
) {

    private val memoryCache = ConcurrentHashMap<String, CatalogEnrichedDetails>()
    private val episodesCache = ConcurrentHashMap<String, List<CatalogEpisode>>()

    suspend fun loadLocalEpisodes(item: CatalogItem): List<CatalogEpisode> = withContext(Dispatchers.IO) {
        resolveLocalSeriesItem(item).episodes
    }

    suspend fun enrich(item: CatalogItem): CatalogEnrichedDetails = withContext(Dispatchers.IO) {
        cacheKey(item)?.let { key ->
            memoryCache[key]?.let { cached ->
                if (item.kind != CatalogKind.SERIES || cached.episodes.isNotEmpty()) {
                    return@withContext cached
                }
            }
        }

        loadPersistedDetails(item)?.let { persisted ->
            cache(persisted, item)
            return@withContext persisted
        }

        val workingItem = resolveLocalSeriesItem(item)

        if (!needsRemoteMetadataEnrich(workingItem)) {
            return@withContext fromCachedItem(workingItem).also { cache(it, item) }
        }

        val playlistId = workingItem.playlistId ?: return@withContext fromCachedItem(workingItem)
        val playlist = playlistRepository.getPlaylistById(playlistId)
            ?: return@withContext fromCachedItem(workingItem)
        if (!playlist.enabled) {
            return@withContext fromCachedItem(workingItem)
        }

        val remote = when (playlist.type) {
            PlaylistType.XTREAM -> loadXtreamDetails(workingItem, playlist)
            PlaylistType.M3U -> return@withContext fromCachedItem(workingItem).also { cache(it, item) }
        }
        if (remote == null) {
            // La petición falló (red, VPN caída, límite de conexiones del panel, `info` vacío...):
            // se devuelve lo que ya se sabía del ítem, pero SIN guardarlo ni en memoria ni en
            // disco. Antes este resultado vacío se persistía con el TTL de 7 días: un solo fallo
            // puntual dejaba esa película "sin información" una semana en ese dispositivo,
            // aunque el mismo título se viera bien en otro (cada uno tiene su propia BD).
            return@withContext fromCachedItem(workingItem)
        }

        val enriched = remote.let { details ->
            if (workingItem.episodes.isNotEmpty() && details.episodes.isEmpty()) {
                details.copy(
                    episodes = workingItem.episodes,
                    seasonCount = workingItem.episodes.mapNotNull { it.season }.distinct().size
                )
            } else {
                details
            }
        }
        // Respuesta "hueca" (el panel contestó pero sin sinopsis ni duración/episodios): se usa
        // para esta vez, pero tampoco se cachea — la siguiente apertura lo vuelve a intentar.
        if (enriched.hasRemoteContent(item.kind)) {
            persistDetails(enriched, item, playlistId)
            cache(enriched, item)
        }
        enriched
    }

    private suspend fun loadPersistedDetails(item: CatalogItem): CatalogEnrichedDetails? {
        val playlistId = item.playlistId ?: return null
        val now = System.currentTimeMillis()
        val persisted = when (item.kind) {
            CatalogKind.MOVIES -> {
                val streamId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
                vodDetailDao.getValid(playlistId, streamId, now)?.toCatalogEnrichedDetails()
            }
            CatalogKind.SERIES -> {
                val seriesId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
                seriesDetailDao.getValid(playlistId, seriesId, now)?.toCatalogEnrichedDetails()
            }
        }
        // Autocuración: las filas vacías que dejó guardadas el fallo antiguo (ver enrich) se
        // ignoran, así se vuelve a pedir al panel y el upsert las sobrescribe con datos buenos.
        // También se ignoran (y se vuelven a pedir) las de películas con la URL de OTRA película:
        // las dejó guardadas el emparejamiento antiguo del historial y duran 7 días en la caché.
        val streamIdForUrl = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
        return persisted
            ?.takeIf { it.hasRemoteContent(item.kind) }
            ?.takeUnless { item.kind == CatalogKind.MOVIES && StreamUrlIdentity.contradictsId(it.streamUrl, streamIdForUrl) }
    }

    private suspend fun persistDetails(
        details: CatalogEnrichedDetails,
        item: CatalogItem,
        playlistId: Long
    ) {
        val fetchedAt = System.currentTimeMillis()
        val expiresAt = fetchedAt + DETAIL_TTL_MS
        when (item.kind) {
            CatalogKind.MOVIES -> {
                val streamId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
                vodDetailDao.upsert(
                    details.toVodDetailEntity(
                        playlistId = playlistId,
                        streamId = streamId,
                        fetchedAt = fetchedAt,
                        expiresAt = expiresAt
                    )
                )
            }
            CatalogKind.SERIES -> {
                val seriesId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
                if (details.plot.isNullOrBlank() && details.episodes.isEmpty()) return
                seriesDetailDao.upsert(
                    details.toSeriesDetailEntity(
                        playlistId = playlistId,
                        seriesId = seriesId,
                        fetchedAt = fetchedAt,
                        expiresAt = expiresAt
                    )
                )
            }
        }
    }

    private suspend fun resolveLocalSeriesItem(item: CatalogItem): CatalogItem {
        if (item.kind != CatalogKind.SERIES || item.episodes.isNotEmpty()) return item
        cacheKey(item)?.let { key -> episodesCache[key] }?.let { cached ->
            if (cached.isNotEmpty()) return item.copy(episodes = cached)
        }

        val playlistId = item.playlistId ?: return item
        if (playlistRepository.getPlaylistById(playlistId) == null) return item

        val localSeries = playlistRepository.findCachedSeriesById(
            playlistId = playlistId,
            seriesId = item.id,
            streamId = item.streamId,
            parseEpisodes = true
        ) ?: return item
        val localItem = localSeries.toCatalogItem(playlistId)
        if (localItem.episodes.isEmpty() && localItem.plot.isBlank()) return item

        if (localItem.episodes.isNotEmpty()) {
            cacheKey(item)?.let { key -> episodesCache[key] = localItem.episodes }
        }

        return item.copy(
            episodes = localItem.episodes.ifEmpty { item.episodes },
            plot = item.plot.ifBlank { localItem.plot },
            genre = item.genre ?: localItem.genre,
            rating = item.rating ?: localItem.rating,
            year = item.year ?: localItem.year,
            director = item.director ?: localItem.director,
            cast = item.cast ?: localItem.cast,
            backdrop = item.backdrop ?: localItem.backdrop,
            cover = item.cover ?: localItem.cover,
            categoryId = item.categoryId ?: localItem.categoryId
        )
    }

    private fun needsRemoteMetadataEnrich(item: CatalogItem): Boolean {
        val hasPlot = item.plot.trim().length >= MIN_PLOT_LENGTH
        return when (item.kind) {
            CatalogKind.MOVIES -> (!hasPlot ||
                item.streamUrl.isNullOrBlank() ||
                item.duration.isNullOrBlank())
            CatalogKind.SERIES -> !hasPlot || item.episodes.isEmpty()
        }
    }

    private fun cacheKey(item: CatalogItem): String? {
        val playlistId = item.playlistId ?: return null
        return "$playlistId:${item.kind.name}:${item.id}"
    }

    private fun cache(details: CatalogEnrichedDetails, item: CatalogItem) {
        cacheKey(item)?.let { key ->
            if (memoryCache.size >= MAX_CACHE_ENTRIES) {
                memoryCache.keys.firstOrNull()?.let { memoryCache.remove(it) }
            }
            memoryCache[key] = details
        }
    }

    /** @return null si no se pudo obtener nada real del panel (el llamante NO debe cachearlo). */
    private fun loadXtreamDetails(item: CatalogItem, playlist: PlaylistEntity): CatalogEnrichedDetails? {
        val serverUrl = playlist.serverUrl.orEmpty()
        val username = playlist.username.orEmpty()
        val password = playlist.password.orEmpty()
        if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) {
            return null
        }

        return try {
            when (item.kind) {
                CatalogKind.MOVIES -> loadXtreamMovie(item, serverUrl, username, password)
                CatalogKind.SERIES -> loadXtreamSeries(item, serverUrl, username, password)
            }
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudieron cargar detalles Xtream para ${item.id}", e)
            null
        }
    }

    /**
     * ¿Trae algo que solo puede venir de get_vod_info / get_series_info? Caso real visto en
     * dispositivo: para una película recién añadida, el panel contesta 200 con un `info` aún
     * sin rellenar (sin plot/director/cast, `duration: "0"`) y completa los metadatos de TMDB
     * más tarde. Cachear esa respuesta "hueca" dejaba la ficha sin sinopsis 7 días. La
     * duración NO cuenta como contenido precisamente porque llega como "0" en ese caso.
     */
    private fun CatalogEnrichedDetails.hasRemoteContent(kind: CatalogKind): Boolean = when (kind) {
        CatalogKind.MOVIES -> !plot.isNullOrBlank() || !director.isNullOrBlank() || !cast.isNullOrBlank()
        CatalogKind.SERIES -> !plot.isNullOrBlank() || episodes.isNotEmpty()
    }

    private fun loadXtreamMovie(
        item: CatalogItem,
        serverUrl: String,
        username: String,
        password: String
    ): CatalogEnrichedDetails {
        val streamId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
        val response = xtreamApiClient.getVodInfo(serverUrl, username, password, streamId)
        val info = response.optJSONObject("info") ?: JSONObject()
        val extension = TextFormatter.normalizeExtension(
            info.optString("container_extension"),
            item.containerExtension
        )
        // Orden pedido para el fondo de película: backdrop_path (fanart horizontal) → movie_image
        // → cover_big. Solo si get_vod_info no trae ninguna de las tres se cae a lo que ya
        // venía del listado. firstImageUrl en las tres: algunos paneles las sirven como array.
        val backdrop = TextFormatter.pickFirstNonBlank(
            TextFormatter.firstImageUrl(info, "backdrop_path"),
            TextFormatter.firstImageUrl(info, "movie_image"),
            TextFormatter.firstImageUrl(info, "cover_big"),
            item.backdrop,
            item.cover
        )

        return CatalogEnrichedDetails(
            title = info.optString("name").ifBlank { item.name },
            genre = info.optString("genre").ifBlank { item.genre },
            rating = TextFormatter.formatRating(info.optString("rating"), item.rating),
            year = TextFormatter.formatYear(info.optString("releasedate"), item.year),
            duration = TextFormatter.formatDuration(info.optString("duration")),
            director = info.optString("director").ifBlank { item.director },
            cast = info.optString("cast").ifBlank { item.cast },
            plot = info.optString("plot").ifBlank { item.plot },
            backdropUrl = backdrop,
            youtubeTrailer = TextFormatter.youtubeVideoId(info.optString("youtube_trailer")),
            streamUrl = item.streamUrl?.takeUnless { StreamUrlIdentity.contradictsId(it, streamId) } ?: XtreamStreamUrls.movie(
                serverUrl, username, password, streamId, extension
            )
        )
    }

    private fun loadXtreamSeries(
        item: CatalogItem,
        serverUrl: String,
        username: String,
        password: String
    ): CatalogEnrichedDetails {
        val seriesId = item.streamId?.takeIf { it.isNotBlank() } ?: item.id
        val response = xtreamApiClient.getSeriesInfo(serverUrl, username, password, seriesId)
        val info = response.optJSONObject("info") ?: JSONObject()
        val seasonsJson = response.optJSONArray("seasons") ?: JSONArray()
        val episodesJson = response.optJSONObject("episodes") ?: JSONObject()

        val episodes = parseEpisodes(episodesJson, serverUrl, username, password)
        val seasonCount = when {
            seasonsJson.length() > 0 -> seasonsJson.length()
            episodes.isNotEmpty() -> episodes.mapNotNull { it.season }.distinct().size
            else -> 0
        }
        val backdrop = TextFormatter.pickFirstNonBlank(
            TextFormatter.firstImageUrl(info, "backdrop_path"),
            info.optString("cover"),
            item.backdrop,
            item.cover
        )

        return CatalogEnrichedDetails(
            title = info.optString("name").ifBlank { item.name },
            genre = info.optString("genre").ifBlank { item.genre },
            rating = TextFormatter.formatRating(info.optString("rating"), item.rating),
            year = TextFormatter.formatYear(info.optString("releaseDate"), item.year),
            director = info.optString("director").ifBlank { item.director },
            cast = info.optString("cast").ifBlank { item.cast },
            plot = info.optString("plot").ifBlank { item.plot },
            backdropUrl = backdrop,
            youtubeTrailer = TextFormatter.youtubeVideoId(info.optString("youtube_trailer")),
            episodes = episodes.ifEmpty { item.episodes },
            seasonCount = seasonCount
        )
    }

    private fun parseEpisodes(
        episodesJson: JSONObject,
        serverUrl: String,
        username: String,
        password: String
    ): List<CatalogEpisode> {
        val result = mutableListOf<CatalogEpisode>()
        val seasonKeys = episodesJson.keys()
        while (seasonKeys.hasNext()) {
            val seasonKey = seasonKeys.next()
            val seasonNum = seasonKey.toIntOrNull()
            val episodesArray = episodesJson.optJSONArray(seasonKey) ?: continue
            for (i in 0 until episodesArray.length()) {
                val ep = episodesArray.optJSONObject(i) ?: continue
                val episodeId = ep.optString("id")
                if (episodeId.isBlank()) continue
                val extension = TextFormatter.normalizeExtension(ep.optString("container_extension"), null)
                val epInfo = ep.optJSONObject("info")
                val imageUrl = TextFormatter.pickFirstNonBlank(
                    epInfo?.optString("movie_image"),
                    ep.optString("movie_image"),
                    ep.optString("image")
                )
                val episodeNum = ep.optString("episode_num").toIntOrNull()
                result += CatalogEpisode(
                    id = episodeId,
                    code = episodeNum?.let { "E$it" }.orEmpty(),
                    title = ep.optString("title").ifBlank { "Episodio ${episodeNum ?: (i + 1)}" },
                    imageUrl = imageUrl,
                    streamUrl = XtreamStreamUrls.seriesEpisode(
                        serverUrl, username, password, episodeId, extension
                    ),
                    season = seasonNum,
                    episode = episodeNum,
                    containerExtension = extension
                )
            }
        }
        return result.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 }))
    }

    private fun fromCachedItem(item: CatalogItem): CatalogEnrichedDetails = CatalogEnrichedDetails(
        title = item.name,
        genre = item.genre,
        rating = item.rating,
        year = item.year,
        duration = item.duration,
        director = item.director,
        cast = item.cast,
        plot = item.plot,
        backdropUrl = TextFormatter.resolveDetailBackdrop(item.backdrop, item.cover),
        streamUrl = item.streamUrl,
        episodes = item.episodes,
        seasonCount = item.episodes.mapNotNull { it.season }.distinct().size
    )

    fun clearMemoryCache() {
        memoryCache.clear()
        episodesCache.clear()
    }

    suspend fun clearPersistedCache(playlistId: Long? = null) = withContext(Dispatchers.IO) {
        if (playlistId == null) {
            vodDetailDao.deleteExpired(System.currentTimeMillis())
            seriesDetailDao.deleteExpired(System.currentTimeMillis())
        } else {
            vodDetailDao.deleteByPlaylist(playlistId)
            seriesDetailDao.deleteByPlaylist(playlistId)
        }
    }

    companion object {
        private const val TAG = "CatalogDetailRepository"
        private const val MIN_PLOT_LENGTH = 24
        private const val MAX_CACHE_ENTRIES = 64
        private const val DETAIL_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    }
}

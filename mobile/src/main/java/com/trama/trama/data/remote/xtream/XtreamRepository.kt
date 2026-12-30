package com.trama.trama.data.remote.xtream

import android.util.JsonReader
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.catalog.CatalogImportMetrics
import com.trama.trama.data.catalog.CatalogIngestionSink
import com.trama.trama.data.catalog.ImportProgress
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.catalog.CatalogIdentity
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import com.trama.trama.data.model.playlists.ContentType
import com.trama.trama.data.model.playlists.PlaylistAnalysisResult
import com.trama.trama.data.model.playlists.XtreamCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

class XtreamRepository(
    private val apiClient: XtreamApiClient = XtreamApiClient()
) {

    suspend fun analyze(
        serverUrl: String,
        username: String,
        password: String,
        includeTv: Boolean,
        includeVod: Boolean,
        onProgress: (Int, String) -> Unit,
        ingestionSink: CatalogIngestionSink,
        /**
         * Se llama al terminar de descargar cada tipo de contenido que NO es el último (TV,
         * películas), con las categorías conocidas hasta ese momento. Permite publicar esa parte de
         * una primera importación mientras siguen descargándose las demás (ver
         * PlaylistRefreshService). El final de la importación no pasa por aquí: es el resultado.
         */
        onPhaseCompleted: suspend (PlaylistAnalysisResult) -> Unit = {}
    ): PlaylistAnalysisResult = withContext(Dispatchers.IO) {
        val analyzeStartedAt = CatalogImportMetrics.now()
        onProgress(5, "Conectando con el servidor Xtream…")
        val authStartedAt = CatalogImportMetrics.now()
        apiClient.authenticate(serverUrl, username, password)
        CatalogImportMetrics.log("xtream.authenticate", CatalogImportMetrics.elapsedMs(authStartedAt))

        var liveCategories = emptyList<XtreamCategory>()
        var vodCategories = emptyList<XtreamCategory>()
        var seriesCategories = emptyList<XtreamCategory>()

        if (includeTv) {
            onProgress(8, "Obteniendo categorías de TV en directo…")
            val categoriesStartedAt = CatalogImportMetrics.now()
            liveCategories = fetchLiveCategories(serverUrl, username, password)
            CatalogImportMetrics.log(
                "xtream.phase.liveCategories", CatalogImportMetrics.elapsedMs(categoriesStartedAt),
                "count" to liveCategories.size
            )
            onProgress(10, "Importando canales…")
            CatalogDebugLog.catalog("PHASE START live streams (categories=${liveCategories.size})")
            val liveStartedAt = CatalogImportMetrics.now()
            val liveCount = streamLiveStreams(serverUrl, username, password, ingestionSink, onProgress)
            CatalogImportMetrics.log(
                "xtream.phase.liveStreams", CatalogImportMetrics.elapsedMs(liveStartedAt), "count" to liveCount
            )
            CatalogDebugLog.catalog(
                "PHASE END live streams count=$liveCount durationMs=${CatalogImportMetrics.elapsedMs(liveStartedAt)}"
            )
            // Solo si queda algo por descargar: si no, esto ya es el final.
            if (includeVod) onPhaseCompleted(partialResult(liveCategories, vodCategories, seriesCategories))
        }

        if (includeVod) {
            onProgress(45, "Obteniendo categorías de películas…")
            val vodCategoriesStartedAt = CatalogImportMetrics.now()
            vodCategories = fetchVodCategories(serverUrl, username, password)
            CatalogImportMetrics.log(
                "xtream.phase.vodCategories", CatalogImportMetrics.elapsedMs(vodCategoriesStartedAt),
                "count" to vodCategories.size
            )
            onProgress(48, "Importando películas…")
            CatalogDebugLog.catalog("PHASE START vod streams (categories=${vodCategories.size})")
            val vodStartedAt = CatalogImportMetrics.now()
            val vodCount = streamVodStreams(serverUrl, username, password, ingestionSink, onProgress)
            CatalogImportMetrics.log(
                "xtream.phase.vodStreams", CatalogImportMetrics.elapsedMs(vodStartedAt), "count" to vodCount
            )
            CatalogDebugLog.catalog(
                "PHASE END vod streams count=$vodCount durationMs=${CatalogImportMetrics.elapsedMs(vodStartedAt)}"
            )
            onPhaseCompleted(partialResult(liveCategories, vodCategories, seriesCategories))
            onProgress(75, "Obteniendo categorías de series…")
            val seriesCategoriesStartedAt = CatalogImportMetrics.now()
            seriesCategories = fetchSeriesCategories(serverUrl, username, password)
            CatalogImportMetrics.log(
                "xtream.phase.seriesCategories", CatalogImportMetrics.elapsedMs(seriesCategoriesStartedAt),
                "count" to seriesCategories.size
            )
            onProgress(78, "Importando series…")
            CatalogDebugLog.catalog("PHASE START series list (categories=${seriesCategories.size})")
            val seriesStartedAt = CatalogImportMetrics.now()
            val seriesCount = streamSeriesList(serverUrl, username, password, ingestionSink, onProgress)
            CatalogImportMetrics.log(
                "xtream.phase.seriesList", CatalogImportMetrics.elapsedMs(seriesStartedAt), "count" to seriesCount
            )
            CatalogDebugLog.catalog(
                "PHASE END series list count=$seriesCount durationMs=${CatalogImportMetrics.elapsedMs(seriesStartedAt)}"
            )
        }

        onProgress(98, "Finalizando importación…")
        CatalogImportMetrics.log("xtream.analyzeTotal", CatalogImportMetrics.elapsedMs(analyzeStartedAt))

        partialResult(liveCategories, vodCategories, seriesCategories)
    }

    /** El contenido va por el sink; el resultado solo lleva las categorías (las conocidas hasta ahora). */
    private fun partialResult(
        liveCategories: List<XtreamCategory>,
        vodCategories: List<XtreamCategory>,
        seriesCategories: List<XtreamCategory>
    ) = PlaylistAnalysisResult(
        playlistType = PlaylistType.XTREAM,
        channels = emptyList(),
        movies = emptyList(),
        series = emptyList(),
        liveCategories = liveCategories,
        vodCategories = vodCategories,
        seriesCategories = seriesCategories
    )

    private fun streamLiveStreams(
        serverUrl: String,
        username: String,
        password: String,
        sink: CatalogIngestionSink,
        onProgress: (Int, String) -> Unit
    ): Int {
        var index = 0
        fetchStreamsSafely("live streams") {
            apiClient.forEachLiveStream(serverUrl, username, password) { reader ->
                sink.appendChannel(parseLiveStreamFromReader(reader, index))
                index++
                reportStreamingProgress(index, LIVE_STREAM_BASE, LIVE_STREAM_SPAN, "Importando canales…", onProgress)
            }
        }
        return index
    }

    private fun streamVodStreams(
        serverUrl: String,
        username: String,
        password: String,
        sink: CatalogIngestionSink,
        onProgress: (Int, String) -> Unit
    ): Int {
        var index = 0
        fetchStreamsSafely("vod streams") {
            apiClient.forEachVodStream(serverUrl, username, password) { reader ->
                sink.appendMovie(parseVodStreamFromReader(reader, index))
                index++
                reportStreamingProgress(index, VOD_STREAM_BASE, VOD_STREAM_SPAN, "Importando películas…", onProgress)
            }
        }
        return index
    }

    private fun streamSeriesList(
        serverUrl: String,
        username: String,
        password: String,
        sink: CatalogIngestionSink,
        onProgress: (Int, String) -> Unit
    ): Int {
        var index = 0
        fetchSeriesSafely {
            apiClient.forEachSeriesEntry(serverUrl, username, password) { reader ->
                sink.appendSeries(parseSeriesFromReader(reader, index))
                index++
                reportStreamingProgress(index, SERIES_STREAM_BASE, SERIES_STREAM_SPAN, "Importando series…", onProgress)
            }
        }
        return index
    }

    /**
     * Progreso real: cuenta elementos realmente escritos, no una estimación — se reporta cada
     * [PROGRESS_STEP] para no saturar al observador con una llamada por elemento.
     */
    private fun reportStreamingProgress(
        index: Int,
        base: Int,
        span: Int,
        label: String,
        onProgress: (Int, String) -> Unit
    ) {
        if (index % PROGRESS_STEP != 0) return
        onProgress(ImportProgress.saturating(index, base, span), "$label $index importados")
    }

    private fun fetchLiveCategories(
        serverUrl: String,
        username: String,
        password: String
    ): List<XtreamCategory> = fetchCategoriesSafely("live categories") {
        apiClient.getLiveCategories(serverUrl, username, password)
    }

    private fun fetchStreamsSafely(label: String, block: () -> Unit) {
        try {
            block()
        } catch (e: XtreamApiClient.XtreamAuthException) {
            throw e
        } catch (e: XtreamApiClient.XtreamConnectionException) {
            throw e
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudo obtener $label", e)
        }
    }

    private fun fetchSeriesSafely(block: () -> Unit) = fetchStreamsSafely("series list", block)

    private fun fetchVodCategories(
        serverUrl: String,
        username: String,
        password: String
    ): List<XtreamCategory> = fetchCategoriesSafely("vod categories") {
        apiClient.getVodCategories(serverUrl, username, password)
    }

    private fun fetchSeriesCategories(
        serverUrl: String,
        username: String,
        password: String
    ): List<XtreamCategory> = fetchCategoriesSafely("series categories") {
        apiClient.getSeriesCategories(serverUrl, username, password)
    }

    private fun fetchCategoriesSafely(label: String, block: () -> JSONArray): List<XtreamCategory> {
        return try {
            parseCategories(block())
        } catch (e: XtreamApiClient.XtreamAuthException) {
            throw e
        } catch (e: XtreamApiClient.XtreamConnectionException) {
            throw e
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudo obtener $label", e)
            emptyList()
        }
    }

    private fun parseLiveStreamFromReader(reader: JsonReader, fallbackIndex: Int): AnalyzedItem {
        reader.beginObject()
        var name = ""
        var logo: String? = null
        var tvgId: String? = null
        var streamId: String? = null
        var categoryId: String? = null
        var listOrder = fallbackIndex
        val extras = linkedMapOf<String, String>()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "name" -> name = XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                "stream_icon" -> logo = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "epg_channel_id" -> tvgId = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "stream_id" -> streamId = XtreamJsonStreaming.readStreamId(reader)
                "category_id" -> categoryId = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "num" -> listOrder = XtreamJsonStreaming.readListOrder(reader, fallbackIndex)
                "tv_archive" -> extras["tv_archive"] = XtreamJsonStreaming.readArchiveFlag(reader)
                "tv_archive_duration" -> extras["tv_archive_duration"] =
                    XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return AnalyzedItem(
            name = name,
            type = ContentType.LIVE,
            logo = logo,
            tvgId = tvgId,
            streamId = streamId,
            categoryId = categoryId,
            listOrder = listOrder,
            extraAttributes = extras
        )
    }

    private fun parseVodStreamFromReader(reader: JsonReader, fallbackIndex: Int): AnalyzedItem {
        reader.beginObject()
        var name = ""
        var logo: String? = null
        var streamId: String? = null
        var categoryId: String? = null
        var listOrder = fallbackIndex
        val extras = linkedMapOf<String, String>()
        while (reader.hasNext()) {
            when (val key = reader.nextName()) {
                "name" -> name = XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                "stream_icon" -> logo = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "stream_id" -> streamId = XtreamJsonStreaming.readStreamId(reader)
                "category_id" -> categoryId = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "num" -> listOrder = XtreamJsonStreaming.readListOrder(reader, fallbackIndex)
                in VOD_CATALOG_EXTRA_KEYS -> XtreamJsonStreaming.readCatalogExtra(reader, key, extras)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return AnalyzedItem(
            name = name,
            type = ContentType.MOVIE,
            logo = logo,
            streamId = streamId,
            categoryId = categoryId,
            listOrder = listOrder,
            extraAttributes = extras
        )
    }

    private fun parseSeriesFromReader(reader: JsonReader, fallbackIndex: Int): AnalyzedSeries {
        reader.beginObject()
        var name = ""
        var logo: String? = null
        var seriesId: String? = null
        var categoryId: String? = null
        var listOrder = fallbackIndex
        val extras = linkedMapOf<String, String>()
        while (reader.hasNext()) {
            when (val key = reader.nextName()) {
                "name" -> name = XtreamJsonStreaming.readOptionalString(reader).orEmpty()
                "cover" -> logo = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "series_id" -> seriesId = XtreamJsonStreaming.readStreamId(reader)
                "category_id" -> categoryId = XtreamJsonStreaming.readOptionalString(reader)?.takeIf { it.isNotBlank() }
                "num" -> listOrder = XtreamJsonStreaming.readListOrder(reader, fallbackIndex)
                in SERIES_CATALOG_EXTRA_KEYS -> XtreamJsonStreaming.readCatalogExtra(reader, key, extras)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        seriesId?.let { extras["series_id"] = it }
        categoryId?.let { extras["category_id"] = it }
        return AnalyzedSeries(
            name = name,
            logo = logo,
            groupTitle = categoryId,
            listOrder = listOrder,
            episodes = emptyList(),
            extraAttributes = extras,
            identity = CatalogIdentity.xtreamSeriesId(seriesId, name)
        )
    }

    private fun parseCategories(array: JSONArray): List<XtreamCategory> {
        if (array.length() == 0) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val categoryId = item.optString("category_id")
                val categoryName = item.optString("category_name")
                if (categoryId.isBlank() && categoryName.isBlank()) continue
                add(
                    XtreamCategory(
                        categoryId = categoryId.ifBlank { categoryName },
                        categoryName = categoryName.ifBlank { categoryId },
                        parentId = item.optString("parent_id").ifBlank { null }
                    )
                )
            }
        }
    }

    companion object {
        private const val TAG = "XtreamRepository"

        private const val PROGRESS_STEP = 250
        private const val LIVE_STREAM_BASE = 10
        private const val LIVE_STREAM_SPAN = 30
        private const val VOD_STREAM_BASE = 48
        private const val VOD_STREAM_SPAN = 25
        private const val SERIES_STREAM_BASE = 78
        private const val SERIES_STREAM_SPAN = 19

        private val VOD_CATALOG_EXTRA_KEYS = setOf(
            "plot", "added", "genre", "rating", "rating_5based",
            "releaseDate", "year", "director", "cast",
            "backdrop_path", "movie_image", "container_extension"
        )

        private val SERIES_CATALOG_EXTRA_KEYS = setOf(
            "plot", "last_modified", "genre", "rating", "rating_5based",
            "releaseDate", "year", "director", "cast", "backdrop_path"
        )
    }
}

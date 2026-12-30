package com.trama.trama.data.repository

import com.trama.trama.data.analysis.ContentClassifier
import com.trama.trama.data.analysis.M3ULoader
import com.trama.trama.data.analysis.M3URawEntry
import com.trama.trama.data.analysis.SeriesInfoExtractor
import com.trama.trama.data.catalog.CatalogIngestionSink
import com.trama.trama.data.model.catalog.CatalogIdentity
import com.trama.trama.data.catalog.ImportProgress
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import com.trama.trama.data.model.playlists.ContentType
import com.trama.trama.data.model.playlists.PlaylistAnalysisException
import com.trama.trama.data.model.playlists.PlaylistAnalysisOutput
import com.trama.trama.data.model.playlists.PlaylistAnalysisRequest
import com.trama.trama.data.model.playlists.PlaylistAnalysisResult
import com.trama.trama.data.model.playlists.XtreamCategory
import com.trama.trama.data.model.playlists.toSeriesPlaylistCategories
import com.trama.trama.data.remote.xtream.XtreamApiClient
import com.trama.trama.data.remote.xtream.XtreamRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaylistAnalyzer(
    private val m3uLoader: M3ULoader = M3ULoader()
) {

    suspend fun analyze(
        playlistId: Long,
        request: PlaylistAnalysisRequest,
        onProgress: (Int, String) -> Unit,
        playlistRepository: PlaylistRepository,
        /** Fase intermedia ya descargada (solo Xtream): resultado parcial + el sink que la escribe. */
        onPartialResult: suspend (PlaylistAnalysisResult, CatalogIngestionSink) -> Unit = { _, _ -> }
    ): PlaylistAnalysisOutput = withContext(Dispatchers.IO) {
        val sink = playlistRepository.createIngestionSink(playlistId)
        val result = try {
            when (request.type) {
                PlaylistType.XTREAM -> analyzeXtream(request, onProgress, sink, onPartialResult)
                PlaylistType.M3U -> analyzeM3u(request, onProgress, sink)
            }
        } catch (e: Throwable) {
            // Si el análisis falla, nadie va a llamar a sink.finish(): hay que abortar el
            // escritor en segundo plano aquí o se queda esperando para siempre en una cola vacía.
            sink.cancel()
            throw e
        }
        PlaylistAnalysisOutput(result = result, ingestionSink = sink)
    }

    private suspend fun analyzeXtream(
        request: PlaylistAnalysisRequest,
        onProgress: (Int, String) -> Unit,
        sink: CatalogIngestionSink,
        onPartialResult: suspend (PlaylistAnalysisResult, CatalogIngestionSink) -> Unit
    ): PlaylistAnalysisResult {
        val serverUrl = request.serverUrl?.trim().orEmpty()
        val username = request.username?.trim().orEmpty()
        val password = request.password.orEmpty()
        requireConnectionData(serverUrl, username)

        val xtreamRepository = XtreamRepository(XtreamApiClient(userAgent = request.userAgent))
        return xtreamRepository.analyze(
            serverUrl = serverUrl,
            username = username,
            password = password,
            includeTv = request.includeTv,
            includeVod = request.includeVod,
            onProgress = onProgress,
            ingestionSink = sink,
            onPhaseCompleted = { partial -> onPartialResult(partial, sink) }
        )
    }

    /**
     * A diferencia de Xtream (que ya streamea objeto a objeto desde el `JsonReader`), aquí se
     * clasifica cada entrada M3U y se envía al sink *en cuanto se parsea la línea*, sin esperar a
     * tener el fichero completo — solo los episodios de series se retienen en memoria durante el
     * análisis, porque agruparlos por nombre exige haber visto el fichero entero (pueden aparecer
     * en cualquier orden); canales y películas, que son normalmente el grueso del catálogo, nunca
     * se acumulan.
     */
    private suspend fun analyzeM3u(
        request: PlaylistAnalysisRequest,
        onProgress: (Int, String) -> Unit,
        sink: CatalogIngestionSink
    ): PlaylistAnalysisResult {
        val source = request.m3uUrl?.trim().orEmpty()
        if (source.isEmpty()) throw PlaylistAnalysisException("Falta la URL o ruta del archivo M3U")

        onProgress(5, "Descargando lista M3U…")

        val seriesEpisodesByName = linkedMapOf<String, MutableList<AnalyzedItem>>()
        val liveGroups = linkedSetOf<String>()
        val vodGroups = linkedSetOf<String>()
        var entryIndex = 0

        try {
            m3uLoader.parse(
                source = source,
                userAgent = request.userAgent,
                // `total` no es un total real (M3UParser no conoce el tamaño del fichero de
                // antemano): usar processed/total daba un porcentaje fijo todo el análisis.
                // Progreso real y honesto: crece con cada
                // línea procesada de verdad, sin fingir saber cuánto queda.
                onProgress = { processed, _ ->
                    onProgress(
                        ImportProgress.saturating(processed, base = 5, span = 80),
                        "Analizando entradas M3U… $processed procesadas"
                    )
                }
            ) { entry ->
                try {
                    val item = mapM3uEntry(entry, entryIndex++)
                    when (item.type) {
                        ContentType.LIVE -> if (request.includeTv) {
                            sink.appendChannel(item)
                            item.groupTitle?.trim()?.takeIf { it.isNotEmpty() }?.let(liveGroups::add)
                        }
                        ContentType.MOVIE -> if (request.includeVod) {
                            sink.appendMovie(item)
                            item.groupTitle?.trim()?.takeIf { it.isNotEmpty() }?.let(vodGroups::add)
                        }
                        ContentType.SERIES -> if (request.includeVod) {
                            val key = item.seriesName ?: item.name
                            seriesEpisodesByName.getOrPut(key) { mutableListOf() } += item
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            throw when (e) {
                is PlaylistAnalysisException -> e
                is M3ULoader.M3ULoadException -> PlaylistAnalysisException(
                    e.message ?: "No se pudo cargar la lista M3U", e
                )
                else -> PlaylistAnalysisException("No se pudo leer la lista M3U", e)
            }
        }

        onProgress(90, "Guardando series…")
        val seriesList = if (request.includeVod) groupSeries(seriesEpisodesByName) else emptyList()
        seriesList.forEach { sink.appendSeries(it) }

        val liveCategories = liveGroups.map { XtreamCategory(categoryId = it, categoryName = it) }
        val vodCategories = vodGroups.map { XtreamCategory(categoryId = it, categoryName = it) }
        val seriesCategories = if (request.includeVod) seriesList.toSeriesPlaylistCategories() else emptyList()

        onProgress(98, "Finalizando importación…")
        return PlaylistAnalysisResult(
            playlistType = PlaylistType.M3U,
            channels = emptyList(),
            movies = emptyList(),
            series = emptyList(),
            liveCategories = liveCategories,
            vodCategories = vodCategories,
            seriesCategories = seriesCategories
        )
    }

    private fun requireConnectionData(serverUrl: String, username: String) {
        if (serverUrl.isEmpty() || username.isEmpty()) {
            throw PlaylistAnalysisException("Faltan datos de conexión Xtream")
        }
    }

    private fun mapM3uEntry(entry: M3URawEntry, listOrder: Int): AnalyzedItem {
        val knownKeys = setOf(
            "tvg-name", "tvg_name", "tvg-id", "tvg_id", "group-title", "group_title",
            "tvg-logo", "tvg_logo", "cuid", "catchup-type", "catchup_type",
            "catchup-days", "catchup_days", "display-name"
        )
        val title = entry.displayName
        val type = ContentClassifier.classify(title, entry.url)
        val seriesInfo = if (type == ContentType.SERIES) SeriesInfoExtractor.extract(title) else null
        return AnalyzedItem(
            name = title,
            type = type,
            url = entry.url,
            tvgName = entry.attributes["tvg-name"] ?: entry.attributes["tvg_name"],
            tvgId = entry.attributes["tvg-id"] ?: entry.attributes["tvg_id"],
            groupTitle = entry.attributes["group-title"] ?: entry.attributes["group_title"],
            logo = entry.attributes["tvg-logo"] ?: entry.attributes["tvg_logo"],
            cuid = entry.attributes["cuid"],
            catchupType = entry.attributes["catchup-type"] ?: entry.attributes["catchup_type"],
            catchupDays = entry.attributes["catchup-days"] ?: entry.attributes["catchup_days"],
            seriesName = seriesInfo?.seriesName,
            seriesExactName = seriesInfo?.exactSeriesName,
            season = seriesInfo?.season,
            episode = seriesInfo?.episode,
            listOrder = listOrder,
            extraAttributes = entry.attributes.filterKeys { it !in knownKeys }
        )
    }

    private fun groupSeries(episodesByName: Map<String, List<AnalyzedItem>>): List<AnalyzedSeries> =
        episodesByName.map { (groupingKey, groupedEpisodes) ->
            val first = groupedEpisodes.first()
            AnalyzedSeries(
                // Nombre a MOSTRAR (título de la ficha): el mismo recortado/limpiado que ya se
                // usaba para agrupar, sin cambios de comportamiento aquí. Distinto de `identity`
                // más abajo, que nunca usa `groupingKey`.
                name = groupingKey,
                logo = first.logo,
                groupTitle = first.groupTitle,
                listOrder = first.listOrder,
                episodes = groupedEpisodes,
                extraAttributes = first.extraAttributes,
                // IDENTIDAD, nunca `groupingKey` (recortada/limpiada por SeriesInfoExtractor
                // para decidir qué episodios van juntos, pero prohibida como identidad
                // persistente). El respaldo cuando
                // `SeriesInfoExtractor.extract()` no encontró patrón de temporada/episodio
                // (`seriesExactName == null`) es `first.name`: el título crudo del primer
                // episodio del grupo tal cual llegó del M3U, sin recorte ni normalización de
                // ningún tipo — no la variable de agrupación.
                identity = CatalogIdentity.m3uSeriesId(first.seriesExactName ?: first.name)
            )
        }

    companion object
}

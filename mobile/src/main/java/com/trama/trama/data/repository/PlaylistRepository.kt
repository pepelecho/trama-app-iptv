package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.catalog.CatalogIngestionService
import com.trama.trama.data.catalog.CatalogIngestionSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.trama.trama.data.local.dao.CategoryDao
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.dao.EpgChannelResolutionDao
import com.trama.trama.data.local.dao.EpgSourceDao
import com.trama.trama.data.local.dao.EpisodeDao
import com.trama.trama.data.local.dao.MovieDao
import com.trama.trama.data.local.dao.PlaylistDao
import com.trama.trama.data.local.dao.SeriesDao
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.local.mapper.toAnalyzedItem
import com.trama.trama.data.local.mapper.toAnalyzedSeries
import com.trama.trama.data.local.mapper.toCategoryEntities
import com.trama.trama.data.local.mapper.toPlaylistCategoryItem
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import com.trama.trama.data.model.playlists.CategoryGroups
import com.trama.trama.data.model.playlists.PlaylistAnalysisOutput
import com.trama.trama.data.model.playlists.PlaylistAnalysisRequest
import com.trama.trama.data.model.playlists.PlaylistAnalysisResult
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.PlaylistContentDiagnostics
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import kotlinx.coroutines.flow.Flow

class PlaylistRepository(
    private val playlistDao: PlaylistDao,
    private val categoryDao: CategoryDao,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao,
    private val epgSourceDao: EpgSourceDao,
    /** Resolución persistida canal Trama -> canal EPG (ver EpgChannelResolutionStore/TvEpgService):
     *  sin borrarla aquí junto con epgSourceDao, las filas de una playlist eliminada o descartada
     *  quedaban huérfanas en `epg_channel_resolutions` para siempre -- nada vuelve a consultar ese
     *  playlistId, así que nunca se detectaban ni se limpiaban solas. */
    private val epgChannelResolutionDao: EpgChannelResolutionDao,
    private val catalogIngestionService: CatalogIngestionService,
    /** Cancela cualquier importación de WorkManager en curso para un id (independiente del job
     * en memoria de [com.trama.trama.data.repository.PlaylistRefreshJobStore], que cada llamador
     * ya cancela por su cuenta antes de borrar). */
    private val cancelImportWork: (Long) -> Unit,
    /** Encola la limpieza pesada del catálogo tras un borrado ya confirmado. */
    private val enqueueCleanup: (Long) -> Unit,
    private val playlistAnalyzer: PlaylistAnalyzer = PlaylistAnalyzer()
) {

    fun getPlaylists(): Flow<List<PlaylistEntity>> = playlistDao.getAllFlow()

    suspend fun getEnabledPlaylists(): List<PlaylistEntity> = playlistDao.getAllEnabled()

    suspend fun count(): Int = playlistDao.count()

    suspend fun getNextPosition(): Int = playlistDao.count()

    suspend fun getPlaylistById(id: Long): PlaylistEntity? = playlistDao.getById(id)

    /** [excludeId] = id de la propia lista al comprobar un renombrado, o 0L al crear una lista
     * nueva (ningún id real es 0, el id de Room es AUTOINCREMENT desde 1). */
    suspend fun isNameTaken(name: String, excludeId: Long = 0L): Boolean =
        playlistDao.existsByName(name, excludeId)

    suspend fun insertPlaylist(playlist: PlaylistEntity): Long = playlistDao.insert(playlist)

    suspend fun updatePlaylist(playlist: PlaylistEntity) {
        playlistDao.update(playlist)
    }

    suspend fun updateAllPlaylists(playlists: List<PlaylistEntity>) {
        playlistDao.updateAll(playlists)
    }

    /**
     * Eliminación en dos tiempos: borra ya mismo solo las
     * filas pequeñas (`playlists`, `categories`, `epg_sources` — decenas de filas como mucho), así
     * que el usuario ve la lista desaparecer al instante sea cual sea su tamaño. El catálogo
     * asociado (channels/movies/series/episodes, potencialmente cientos de miles de filas) se
     * limpia después, en segundo plano ([enqueueCleanup]).
     *
     * Es seguro dejar esas filas huérfanas mientras tanto: `playlistId` se guarda por valor en
     * todo el proyecto (nunca hay FK), todo lector empieza siempre por `getEnabledPlaylists()` /
     * `getPlaylistById()` — con la fila `playlists` ya borrada, nada vuelve a tocar esas filas
     * hasta que la limpieza las borre — y el id de Room es `AUTOINCREMENT`, así que nunca se
     * recicla para una playlist nueva.
     */
    suspend fun deletePlaylist(playlist: PlaylistEntity) = withContext(Dispatchers.IO) {
        // Best-effort: un fallo al hablar con WorkManager (cancelar el import o encolar la
        // limpieza) nunca debe impedir el borrado en sí, que es la parte que el usuario está
        // esperando ver reflejada ya. En el peor caso queda una importación zombi o un catálogo
        // sin recoger — recuperable, frente a no poder borrar la lista en absoluto.
        runCatching { cancelImportWork(playlist.id) }
            .onFailure { e -> TramaLog.w(TAG, "Error al cancelar importación al borrar", e) }
        categoryDao.deleteByPlaylist(playlist.id)
        epgSourceDao.deleteByPlaylist(playlist.id)
        epgChannelResolutionDao.deleteByPlaylist(playlist.id)
        playlistDao.delete(playlist)
        runCatching { enqueueCleanup(playlist.id) }
            .onFailure { e -> TramaLog.w(TAG, "Error al encolar limpieza tras borrar", e) }
    }

    /**
     * Descarta una playlist "borrador" creada para poder empezar a analizar/escribir su catálogo
     * de forma incremental antes de que el usuario confirme el alta (asistente cancelado o
     * análisis fallido antes de guardar).
     */
    suspend fun discardDraftPlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        catalogIngestionService.clearPlaylistCatalog(playlistId)
        categoryDao.deleteByPlaylist(playlistId)
        epgSourceDao.deleteByPlaylist(playlistId)
        epgChannelResolutionDao.deleteByPlaylist(playlistId)
        playlistDao.deleteById(playlistId)
    }

    /**
     * Descarta el catálogo de staging de una playlist ya existente cuyo reanálisis/refresco se
     * canceló o falló antes de promoverse — la playlist real y su catálogo anterior quedan
     * intactos.
     */
    suspend fun discardStagedIngestion(stagingPlaylistId: Long) = withContext(Dispatchers.IO) {
        catalogIngestionService.clearPlaylistCatalog(stagingPlaylistId)
    }

    /**
     * [ingestionPlaylistId] es el id contra el que ya se escribió el catálogo durante el análisis
     * (ver [createIngestionSink]): el propio [playlistId] para una playlist nueva, o un id de
     * staging para una reimportación de una playlist existente, en cuyo caso aquí se promueve al
     * id real.
     */
    suspend fun adoptContentCache(
        playlistId: Long,
        ingestionPlaylistId: Long,
        analysisResult: PlaylistAnalysisResult,
        ingestionSink: CatalogIngestionSink?
    ) = withContext(Dispatchers.IO) {
        val willPromote = ingestionPlaylistId != playlistId
        // rebuildFts=false cuando va a promoverse: promote() ya hace su propio rebuild completo
        // tras la reasignación, así que reconstruir aquí también sería indexar dos veces (ver
        // comentario en CatalogIngestionSink.finish).
        ingestionSink?.finish(rebuildFts = !willPromote)
        if (willPromote) {
            catalogIngestionService.promote(ingestionPlaylistId, playlistId)
        }
        persistCategories(playlistId, analysisResult)
        playlistDao.updateCatalogContentRevision(playlistId, System.currentTimeMillis())
    }

    /**
     * Purga las categorías guardadas (`selectedCategories`/editor de listas) de varios playlistIds
     * a la vez. Pensada para tras restaurar un backup: `playlists` se reemplaza entero con ids
     * autogenerados que casi siempre coinciden con los que ya tenía OTRA playlist local, así que
     * sus categorías guardadas quedarían mezcladas (nombre de lista nuevo, categorías de la lista
     * vieja que tenía ese mismo id) hasta la próxima sincronización real.
     */
    suspend fun clearCategoriesFor(playlistIds: Collection<Long>) = withContext(Dispatchers.IO) {
        for (playlistId in playlistIds) {
            categoryDao.deleteByPlaylist(playlistId)
            clearEmbeddedCatalog(playlistId)
        }
    }

    /**
     * Vacía SOLO el catálogo derivado (`catalog.live/vod/series`, la lista de categorías que
     * copió la última importación) embebido en `selectedCategories`; `selection` y `displayOrder`
     * (las preferencias del usuario) se conservan tal cual y el formato del JSON no cambia.
     *
     * Va de la mano de [clearCategoriesFor]: tras restaurar un backup, `selectedCategories` vuelve
     * intacto (con el catálogo de la lista antigua embebido) mientras `categories`/`series`/... se
     * purgan y la reimportación aún no ha terminado. `CatalogRepository.availableCategoriesFor`
     * prefiere ese catálogo embebido a la tabla `categories`, así que Cine/Series construían
     * categorías con cero filas: pantalla sin filas, sin mensaje de vacío y sin nada enfocable en
     * TV hasta terminar la importación. Con el catálogo embebido vacío, la estructura sale vacía
     * y la pantalla muestra su estado vacío enfocable. La siguiente importación vuelve a rellenar
     * el catálogo embebido (PlaylistRefreshService -> mergeWithExisting) filtrando la selección
     * guardada contra las categorías reales, igual que siempre.
     */
    private suspend fun clearEmbeddedCatalog(playlistId: Long) {
        val playlist = playlistDao.getById(playlistId) ?: return
        val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
        val embedded = stored.catalog
        if (embedded.live.isEmpty() && embedded.vod.isEmpty() && embedded.series.isEmpty()) return
        playlistDao.update(
            playlist.copy(
                selectedCategories = SelectedCategoriesCodec.encode(stored.copy(catalog = CategoryGroups()))
            )
        )
        CatalogDebugLog.catalog(
            "embedded catalog cleared playlistId=$playlistId (was live=${embedded.live.size} vod=${embedded.vod.size} " +
                "series=${embedded.series.size}; selection kept live=${stored.selection.live.size} " +
                "vod=${stored.selection.vod.size} series=${stored.selection.series.size})"
        )
    }

    /**
     * DIAGNÓSTICO (solo lectura, CATALOG_DEBUG): resume en una línea si el estado de una playlist
     * es coherente — categorías embebidas en `selectedCategories` frente a filas reales en Room.
     */
    suspend fun describeCatalogStateForDiagnostics(playlistId: Long): String = withContext(Dispatchers.IO) {
        val playlist = playlistDao.getById(playlistId) ?: return@withContext "playlistId=$playlistId (missing)"
        val embedded = SelectedCategoriesCodec.decode(playlist.selectedCategories).catalog
        "playlistId=$playlistId lastUpdate=${playlist.lastUpdate} " +
            "embeddedCatalog(live=${embedded.live.size} vod=${embedded.vod.size} series=${embedded.series.size}) " +
            "roomCategories=${categoryDao.countByPlaylist(playlistId)} roomChannels=${channelDao.countByPlaylist(playlistId)} " +
            "roomMovies=${movieDao.countByPlaylist(playlistId)} roomSeries=${seriesDao.countByPlaylist(playlistId)}"
    }

    suspend fun persistCategories(playlistId: Long, analysisResult: PlaylistAnalysisResult) {
        categoryDao.replaceForPlaylist(
            playlistId = playlistId,
            categories = analysisResult.toCategoryEntities(playlistId)
        )
    }

    suspend fun createIngestionSink(playlistId: Long): CatalogIngestionSink =
        withContext(Dispatchers.IO) { catalogIngestionService.createSink(playlistId) }

    suspend fun loadCategoriesForKind(playlistId: Long, kind: CategoryKind): List<PlaylistCategoryItem> {
        return categoryDao.getByPlaylistAndKind(playlistId, kind).map { it.toPlaylistCategoryItem() }
    }

    suspend fun loadCategoryGroups(playlistId: Long): CategoryGroups? {
        if (categoryDao.countByPlaylist(playlistId) > 0) {
            return CategoryGroups(
                live = loadCategoriesForKind(playlistId, CategoryKind.LIVE),
                vod = loadCategoriesForKind(playlistId, CategoryKind.VOD),
                series = loadCategoriesForKind(playlistId, CategoryKind.SERIES)
            )
        }
        return deriveCategoryGroupsFromCatalog(playlistId)
    }

    private suspend fun deriveCategoryGroupsFromCatalog(playlistId: Long): CategoryGroups? {
        val liveIds = channelDao.distinctCategoryIds(playlistId)
        val vodIds = movieDao.distinctCategoryIds(playlistId)
        val seriesIds = seriesDao.distinctCategoryIds(playlistId)
        if (liveIds.isEmpty() && vodIds.isEmpty() && seriesIds.isEmpty()) return null
        return CategoryGroups(
            live = liveIds.map { PlaylistCategoryItem(id = it, name = it) },
            vod = vodIds.map { PlaylistCategoryItem(id = it, name = it) },
            series = seriesIds.map { PlaylistCategoryItem(id = it, name = it) }
        )
    }

    /**
     * Contadores para la sección de diagnóstico del editor de listas ("X canales, Y películas,
     * Z series"). Simples `COUNT(*)` a propósito: la deduplicación de verdad (películas por
     * streamId/url, episodios por url) ya ocurre en la ingesta
     * ([com.trama.trama.data.catalog.CatalogIngestionSink.flushMovies]/`flushSeries` — primera
     * aparición conservada, siguientes descartadas antes de llegar a Room), así que estos
     * contadores nunca ven un duplicado que recontar. Canales no se deduplican en ningún punto
     * (dos canales pueden compartir URL legítimamente). Series cuenta filas de `series`, no
     * episodios: una serie con episodios duplicados sigue siendo una sola fila.
     */
    suspend fun loadContentDiagnostics(playlistId: Long): PlaylistContentDiagnostics {
        return PlaylistContentDiagnostics(
            channels = channelDao.countByPlaylist(playlistId),
            movies = movieDao.countByPlaylist(playlistId),
            series = seriesDao.countByPlaylist(playlistId)
        )
    }

    suspend fun analyzePlaylist(
        playlistId: Long,
        request: PlaylistAnalysisRequest,
        onProgress: (Int, String) -> Unit = { _, _ -> },
        onPartialResult: suspend (PlaylistAnalysisResult, CatalogIngestionSink) -> Unit = { _, _ -> }
    ): PlaylistAnalysisOutput = playlistAnalyzer.analyze(playlistId, request, onProgress, this, onPartialResult)

    /**
     * [action] devuelve `true` para seguir recorriendo o `false` para detenerse ya. Sin esto, un
     * buscador que ya encontró lo que necesitaba (p. ej. un canal conocido dentro de una
     * playlist de hasta 20.000 canales) seguía pagando el resto de páginas Room igualmente,
     * aunque descartara cada item al instante -- el `return@forEachCachedChannel` de esos
     * buscadores solo saltaba el resto del CUERPO del lambda para ese item, nunca paraba las
     * siguientes consultas paginadas de este bucle.
     */
    /**
     * Atajo indexado para localizar varios canales ya conocidos por streamId dentro de una
     * playlist (ver [ChannelDao.getByPlaylistAndStreamIds]) sin recorrer [forEachCachedChannel]
     * entero -- una sola consulta `IN` en vez de una por canal, en lotes de
     * [CHANNEL_LOOKUP_CHUNK] (mismo límite que el resto de consultas `IN` de la app). Devuelve un
     * mapa por streamId; si hay streamId duplicados dentro de la misma playlist, se queda con la
     * primera fila encontrada. El llamador debe seguir cayendo a [forEachCachedChannel] para los
     * canales que no aparecen aquí (sin streamId, o coincidencia por URL/nombre).
     */
    suspend fun findChannelsByStreamIds(playlistId: Long, streamIds: List<String>): Map<String, AnalyzedItem> {
        if (streamIds.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, AnalyzedItem>()
        streamIds.distinct().chunked(CHANNEL_LOOKUP_CHUNK).forEach { chunk ->
            channelDao.getByPlaylistAndStreamIds(playlistId, chunk).forEach { entity ->
                val item = entity.toAnalyzedItem()
                result.putIfAbsent(item.streamId.orEmpty(), item)
            }
        }
        return result
    }

    suspend fun forEachCachedChannel(
        playlistId: Long,
        selectedCategoryIds: Set<String>?,
        action: (AnalyzedItem) -> Boolean
    ) {
        val ids = selectedCategoryIds?.toList().orEmpty()
        var offset = 0
        while (true) {
            val batch = if (ids.isEmpty()) {
                channelDao.getByPlaylist(playlistId, CatalogIngestionConstants.QUERY_BATCH, offset)
            } else {
                channelDao.getByCategories(playlistId, ids, CatalogIngestionConstants.QUERY_BATCH, offset)
            }
            if (batch.isEmpty()) break
            for (row in batch) {
                if (!action(row.toAnalyzedItem())) return
            }
            offset += batch.size
        }
    }

    suspend fun findCachedSeriesById(
        playlistId: Long,
        seriesId: String,
        streamId: String? = null,
        parseEpisodes: Boolean = true
    ): AnalyzedSeries? {
        val entity = seriesDao.findByAnyId(playlistId, seriesId, streamId) ?: return null
        val episodes = if (parseEpisodes) {
            episodeDao.getBySeries(playlistId, entity.seriesId).map { ep ->
                AnalyzedItem(
                    name = ep.title ?: ep.name,
                    type = com.trama.trama.data.model.playlists.ContentType.SERIES,
                    url = ep.url,
                    streamId = ep.streamId,
                    season = ep.season,
                    episode = ep.episode,
                    logo = ep.cover,
                    listOrder = ep.listOrder
                )
            }
        } else {
            emptyList()
        }
        return AnalyzedSeries(
            name = entity.name,
            logo = entity.cover,
            groupTitle = entity.categoryId,
            listOrder = entity.listOrder,
            episodes = episodes,
            extraAttributes = buildMap {
                put("series_id", entity.seriesId)
                entity.categoryId?.let { put("category_id", it) }
                entity.plot?.let { put("plot", it) }
                entity.genre?.let { put("genre", it) }
            },
            // `entity.seriesId` ya es la identidad resuelta (CatalogIdentity, aplicada al
            // importar) — reconstruir desde Room no debe recalcular nada.
            identity = entity.seriesId
        )
    }

    suspend fun forEachCachedMovie(
        playlistId: Long,
        selectedCategoryIds: Set<String>?,
        action: (AnalyzedItem) -> Unit
    ) {
        val ids = selectedCategoryIds?.toList().orEmpty()
        var offset = 0
        while (true) {
            val batch = if (ids.isEmpty()) {
                movieDao.getByPlaylist(playlistId, CatalogIngestionConstants.QUERY_BATCH, offset)
            } else {
                movieDao.getByCategories(playlistId, ids, CatalogIngestionConstants.QUERY_BATCH, offset)
            }
            if (batch.isEmpty()) break
            batch.forEach { action(it.toAnalyzedItem()) }
            offset += batch.size
        }
    }

    suspend fun forEachCachedSeries(
        playlistId: Long,
        selectedCategoryIds: Set<String>?,
        parseEpisodes: Boolean = true,
        action: (AnalyzedSeries) -> Unit
    ) {
        val ids = selectedCategoryIds?.toList().orEmpty()
        var offset = 0
        while (true) {
            val batch = if (ids.isEmpty()) {
                seriesDao.getByPlaylist(playlistId, CatalogIngestionConstants.QUERY_BATCH, offset)
            } else {
                seriesDao.getByCategories(playlistId, ids, CatalogIngestionConstants.QUERY_BATCH, offset)
            }
            if (batch.isEmpty()) break
            batch.forEach { entity ->
                val episodes = if (parseEpisodes) {
                    episodeDao.getBySeries(playlistId, entity.seriesId).map { ep ->
                        AnalyzedItem(
                            name = ep.title ?: ep.name,
                            type = com.trama.trama.data.model.playlists.ContentType.SERIES,
                            url = ep.url,
                            streamId = ep.streamId,
                            season = ep.season,
                            episode = ep.episode,
                            logo = ep.cover,
                            listOrder = ep.listOrder
                        )
                    }
                } else {
                    emptyList()
                }
                action(entity.toAnalyzedSeries(episodes))
            }
            offset += batch.size
        }
    }

    suspend fun isPlaylistCacheInaccessible(playlistId: Long): Boolean =
        !catalogIngestionService.hasCatalogData(playlistId)

    /**
     * Igual que [isPlaylistCacheInaccessible] pero también detecta una caché INCOMPLETA por tipo
     * de contenido, no solo totalmente vacía. El chequeo por id es un "OR" a nivel de playlist
     * entera (canales O películas O series > 0): si una lista se creó solo con TV y más tarde se
     * activó VOD, esa importación puede quedar a medias (p. ej. el proceso muere durante la fase
     * de streams VOD, la más lenta) sin que el chequeo por id lo note nunca, porque los canales de
     * TV ya existentes bastan para que dé `false`. Aquí además se compara contra `includeVod`/
     * `includeTv`: si el flag dice que el tipo debería tener contenido y no lo tiene, se considera
     * inaccesible para que [PlaylistUpdateCoordinator.runDueUpdates] la reintente automáticamente
     * en el próximo arranque en vez de quedar así indefinidamente hasta una actualización manual.
     */
    suspend fun isPlaylistCacheInaccessible(playlist: PlaylistEntity): Boolean {
        if (isPlaylistCacheInaccessible(playlist.id)) return true
        if (playlist.includeVod &&
            movieDao.countByPlaylist(playlist.id) <= 0 &&
            seriesDao.countByPlaylist(playlist.id) <= 0
        ) {
            return true
        }
        if (playlist.includeTv && channelDao.countByPlaylist(playlist.id) <= 0) {
            return true
        }
        return false
    }

    companion object {
        private const val TAG = "PlaylistRepository"

        /** Mismo límite que [com.trama.trama.data.epg.EpgRoomEngine.ROOM_IN_CHUNK] para consultas `IN`. */
        private const val CHANNEL_LOOKUP_CHUNK = 400
    }
}

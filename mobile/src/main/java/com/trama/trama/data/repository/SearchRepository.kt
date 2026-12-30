package com.trama.trama.data.repository

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.search.SearchConstants
import com.trama.trama.data.search.SearchTextMatcher
import com.trama.trama.ui.content.model.ProgramItem
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.home.HomePosterMapper
import com.trama.trama.ui.home.model.HomePosterItem
import com.trama.trama.ui.search.SearchDisplayMapper
import com.trama.trama.ui.search.SearchResults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SearchRepository(
    private val catalogRepository: CatalogRepository,
    private val tvGuideRepository: TvGuideRepository,
    private val tvEpgService: TvEpgService,
    private val sportsRepository: SportsRepository,
    private val playlistRepository: PlaylistRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val allChannelEntriesCache: AllChannelEntriesCache,
    private val watchHistoryRepository: WatchHistoryRepository,
    /** Revisión del catálogo ([PlaylistCatalogInvalidator]): la misma que invalida [allChannelEntriesCache]. */
    private val currentCatalogRevision: () -> Long
) {

    /**
     * Índice "canal EPG -> canales del usuario que lo emiten", lo único caro de la búsqueda de
     * programas (recorrer y resolver TODOS los canales de las listas con EPG). Se construye UNA
     * vez por revisión (catálogo + EPG) en un scope propio del repositorio:
     *  - Antes cada búsqueda -- cada letra tecleada -- volvía a recorrer todos los canales
     *    (`loadAllChannelEntries`, sin caché) antes siquiera de lanzar el SQL, y si la siguiente
     *    letra cancelaba la búsqueda a medias, la resolución a medio hacer se tiraba y la siguiente
     *    empezaba de cero. En móvil se teclea mucho más rápido que con un mando: casi ninguna
     *    búsqueda llegaba a terminar ese trabajo, de ahí que allí tardara "una barbaridad".
     *  - En [indexScope] la construcción NO depende de quien la pidió: una búsqueda cancelada
     *    deja de esperarla, pero el trabajo sigue y lo aprovecha la siguiente.
     */
    private val indexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexLock = Any()
    private var indexKey: ProgramIndexKey? = null
    private var indexBuild: Deferred<ProgramChannelIndex>? = null

    /** Una sola consulta pesada de programas a la vez -- ver [searchProgramsPage]. */
    private val programQueryMutex = Mutex()

    /** Al abrir el buscador: deja el índice de canales construyéndose mientras el usuario
     *  escribe, para que la primera búsqueda no tenga que esperarlo entero. */
    suspend fun warmCaches() {
        withContext(Dispatchers.IO) {
            tvGuideRepository.loadStructure()
            val epgPlaylistIds = playlistsWithEpgSources()
            if (epgPlaylistIds.isNotEmpty()) programChannelIndexAsync(epgPlaylistIds)
        }
    }

    suspend fun search(query: String): SearchResults = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < SearchTextMatcher.MIN_QUERY_LENGTH) {
            return@withContext SearchResults.empty(trimmed)
        }

        val catalogQuery = SearchTextMatcher.normalizeCatalogQuery(trimmed)
        val sportsQuery = SearchTextMatcher.normalizeSportsQuery(trimmed)

        coroutineScope {
            SearchResults(
                query = trimmed,
                movies = async { searchMovies(catalogQuery) }.await(),
                series = async { searchSeries(catalogQuery) }.await(),
                programs = async { searchPrograms(catalogQuery) }.await(),
                sports = async { searchSports(sportsQuery) }.await()
            )
        }
    }

    suspend fun searchMovies(normalizedQuery: String): List<HomePosterItem> =
        withContext(Dispatchers.IO) {
            val items = catalogRepository.searchItems(
                kind = CatalogKind.MOVIES,
                normalizedQuery = normalizedQuery,
                limit = SearchConstants.MOVIES_LIMIT
            )
            watchHistoryRepository.mergePlaybackProgress(items).map(HomePosterMapper::fromCatalogItem)
        }

    suspend fun searchSeries(normalizedQuery: String): List<HomePosterItem> =
        withContext(Dispatchers.IO) {
            val items = catalogRepository.searchItems(
                kind = CatalogKind.SERIES,
                normalizedQuery = normalizedQuery,
                limit = SearchConstants.SERIES_LIMIT
            )
            watchHistoryRepository.mergePlaybackProgress(items).map(HomePosterMapper::fromCatalogItem)
        }

    suspend fun searchSports(normalizedQuery: String): List<SportsEvent> =
        withContext(Dispatchers.IO) {
            sportsRepository.searchEvents(normalizedQuery, SearchConstants.SPORTS_LIMIT)
        }

    suspend fun searchPrograms(normalizedQuery: String): List<ProgramItem> =
        withContext(Dispatchers.IO) {
            val overallStart = EpgMetrics.now()
            val epgPlaylistIds = runCatching { playlistsWithEpgSources() }
                .onFailure { TramaLog.w(TAG, "playlistsWithEpgSources() lanzó una excepción", it) }
                .getOrElse { return@withContext emptyList() }
            if (epgPlaylistIds.isEmpty()) {
                TramaLog.d(TAG, "playlistsWithEpgSources=0 -- sin playlists con EPG habilitado")
                return@withContext emptyList()
            }
            val index = awaitProgramChannelIndex(epgPlaylistIds) ?: return@withContext emptyList()
            val indexWaitMs = EpgMetrics.elapsedMs(overallStart)
            val result = searchPrograms(normalizedQuery, epgPlaylistIds, index)
            TramaLog.d(
                TAG,
                "searchPrograms query=\"$normalizedQuery\" playlists=${epgPlaylistIds.size} " +
                    "results=${result.size} indexWaitMs=$indexWaitMs totalMs=${EpgMetrics.elapsedMs(overallStart)}"
            )
            result
        }

    /**
     * Listas en las que tiene sentido buscar programas: con alguna fuente EPG activa Y con guía
     * realmente indexada. Antes bastaba con que la fuente tuviera URL: una lista enorme cuya guía
     * está VACÍA entraba igual, y la primera búsqueda esperaba a cargar y resolver todos sus
     * canales sin poder sacar de ella ni un resultado. Caso real (móvil del usuario, 2026-09-18):
     * lista "IPTV" con 25.979 canales y una fuente EPG con 0 canales y 0 programas -- 55 veces más
     * canales que en su TV (478), de ahí que en TV fuera inmediata y en móvil la primera tardara.
     * Si esa guía llega a descargarse, el conjunto cambia, cambia [ProgramIndexKey] y el índice se
     * rehace solo.
     */
    private suspend fun playlistsWithEpgSources(): Set<Long> {
        return playlistRepository.getEnabledPlaylists()
            .filter { it.includeTv }
            .filter { playlist ->
                epgSourceRepository.getSources(playlist.id).any { it.enabled && it.url.isNotBlank() }
            }
            .filter { playlist -> tvEpgService.hasIndexedEpg(playlist.id) }
            .map { it.id }
            .toSet()
    }

    // ---- Índice canal EPG -> canales del usuario ----

    /** Canal EPG = fuente + id: dos fuentes pueden repetir `channelId` con parrillas distintas. */
    private data class EpgChannelRef(val sourceId: Long, val channelId: String)

    /** Todo lo que, si cambia, deja el índice obsoleto: catálogo/categorías seleccionadas
     *  (`structureKey`), EPG reindexada o fuentes cambiadas (`epgRevision`) y qué listas tienen EPG. */
    private data class ProgramIndexKey(
        val structureKey: Long,
        val catalogRevision: Long,
        val epgRevision: Long,
        val playlistIds: Set<Long>
    )

    /**
     * VARIOS canales del usuario por canal EPG, a propósito. Antes era un mapa de un solo valor
     * (`putIfAbsent`): si dos canales de la lista comparten EPG (mismo tvg-id -- p. ej. un canal
     * añadido a mano reutilizando la EPG de otro, o las variantes HD/FHD de una misma cadena), solo
     * el PRIMERO existía para la búsqueda y el otro no aparecía nunca, aunque la guía sí lo mostrara
     * con su programación.
     */
    private class ProgramChannelIndex(
        val entriesByPlaylist: Map<Long, Map<EpgChannelRef, List<TvGuideChannelEntry>>>
    )

    private suspend fun programChannelIndexAsync(epgPlaylistIds: Set<Long>): Deferred<ProgramChannelIndex> {
        val key = ProgramIndexKey(
            structureKey = tvGuideRepository.loadStructure().cacheKey,
            catalogRevision = currentCatalogRevision(),
            epgRevision = tvEpgService.indexRevisions.value,
            playlistIds = epgPlaylistIds
        )
        return synchronized(indexLock) {
            val current = indexBuild
            // Una construcción fallida no se reutiliza: la siguiente búsqueda lo reintenta.
            val failed = current != null && current.isCompleted && current.getCompletionExceptionOrNull() != null
            if (current != null && indexKey == key && !failed) {
                current
            } else {
                indexKey = key
                indexScope.async { buildProgramChannelIndex(epgPlaylistIds) }.also { indexBuild = it }
            }
        }
    }

    /**
     * Espera el índice distinguiendo las dos cancelaciones posibles: la de ESTA búsqueda (se
     * propaga, como siempre) y la de la CONSTRUCCIÓN -- el recorrido de canales lanza
     * `CancellationException` cuando una navegación invalida las cargas de catálogo en curso
     * ([com.trama.trama.ui.catalog.CatalogLoadSupervisor], típico justo al entrar al buscador). Esa
     * segunda no debe tumbar la búsqueda (ni, vía SearchViewModel, las demás secciones): se
     * reintenta una vez con una construcción nueva.
     */
    private suspend fun awaitProgramChannelIndex(epgPlaylistIds: Set<Long>): ProgramChannelIndex? {
        repeat(INDEX_BUILD_ATTEMPTS) { attempt ->
            try {
                return programChannelIndexAsync(epgPlaylistIds).await()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                TramaLog.w(TAG, "Índice de canales de la búsqueda: intento ${attempt + 1} fallido", e)
            }
        }
        return null
    }

    /**
     * Misma lista de canales que ya comparten el zapeo del reproductor e Inicio
     * ([AllChannelEntriesCache]: si alguno ya la cargó, aquí sale gratis) y misma resolución canal
     * -> EPG que la guía (`resolveChannelRefs`, por lote, sobre `epg_channel_resolutions` ya
     * persistida; un canal recién añadido sin resolución guardada se resuelve aquí bajo demanda).
     */
    private suspend fun buildProgramChannelIndex(epgPlaylistIds: Set<Long>): ProgramChannelIndex {
        val start = EpgMetrics.now()
        // Si Inicio o el reproductor ya recorrieron el catálogo, sale gratis. Si no, se cargan SOLO
        // las listas con guía: recorrer aquí el catálogo entero (p. ej. una lista de 26.000 canales
        // sin EPG) era pagar segundos en la primera búsqueda por canales que no pueden dar nada.
        val entries = allChannelEntriesCache.peek()?.filter { it.playlistId in epgPlaylistIds }
            ?: tvGuideRepository.loadAllChannelEntries(epgPlaylistIds)
        val loadMs = EpgMetrics.elapsedMs(start)
        var epgChannels = 0
        val byPlaylist = LinkedHashMap<Long, Map<EpgChannelRef, List<TvGuideChannelEntry>>>()
        for ((playlistId, playlistEntries) in entries.groupBy { it.playlistId }) {
            val resolved = tvEpgService.resolveChannelRefs(playlistId, playlistEntries.map { it.item })
            val byRef = LinkedHashMap<EpgChannelRef, MutableList<TvGuideChannelEntry>>()
            playlistEntries.forEachIndexed { i, entry ->
                val channel = resolved.getOrNull(i) ?: return@forEachIndexed
                byRef.getOrPut(EpgChannelRef(channel.sourceId, channel.channelId)) { ArrayList(1) } += entry
            }
            epgChannels += byRef.size
            byPlaylist[playlistId] = byRef
        }
        TramaLog.d(
            TAG,
            "programChannelIndex built channels=${entries.size} epgChannels=$epgChannels " +
                "loadMs=$loadMs totalMs=${EpgMetrics.elapsedMs(start)}"
        )
        return ProgramChannelIndex(byPlaylist)
    }

    // ---- Búsqueda de programas ----

    /** Un acierto del SQL ya cruzado con UN canal del usuario que lo emite (`entry == null`: el
     *  canal EPG no corresponde a ningún canal de sus listas). */
    private class ProgramCandidate(
        val hit: EpgRoomEngine.ProgramSearchHit,
        val entry: TvGuideChannelEntry?,
        val playlist: PlaylistEntity
    )

    /**
     * Antes: `LIMIT 30` directamente en SQL sobre TODOS los canales de la fuente EPG, playlist a
     * playlist hasta llenar el cupo. Dos defectos que hacían que un programa existente "no
     * apareciera":
     *  - Una fuente EPG trae miles de canales y el usuario solo tiene una parte: los 30 aciertos
     *    más tempranos se los llevaban casi siempre canales que NO están en sus listas, y el suyo
     *    quedaba fuera del corte.
     *  - La primera playlist podía agotar el cupo: las siguientes (típicamente la última añadida)
     *    ni se consultaban.
     * Ahora cada fuente de cada playlist se consulta con su propio cupo, los aciertos se cruzan con
     * los canales del usuario ANTES de recortar (uno por cada canal que emite ese EPG, ver
     * [ProgramChannelIndex]), y el recorte final es global por hora de inicio. Los aciertos sin
     * canal solo se muestran si no hay ninguno con canal (mismo resultado que antes en ese caso
     * límite, p. ej. una lista cuyo matching EPG no resolvió nada).
     */
    private suspend fun searchPrograms(
        normalizedQuery: String,
        epgPlaylistIds: Set<Long>,
        index: ProgramChannelIndex
    ): List<ProgramItem> {
        // Mismo instante para todos los tramos de esta búsqueda (ver searchProgramsInSource).
        val minEndTime = System.currentTimeMillis()
        val matched = ArrayList<ProgramCandidate>()
        val unmatched = ArrayList<ProgramCandidate>()

        for (playlistId in epgPlaylistIds) {
            val playlist = playlistRepository.getPlaylistById(playlistId) ?: continue
            val entriesByRef = index.entriesByPlaylist[playlistId].orEmpty()
            collectPlaylistCandidates(playlist, entriesByRef, normalizedQuery, minEndTime, matched, unmatched)
        }

        val seenPrograms = hashSetOf<String>()
        return matched.ifEmpty { unmatched }
            .sortedWith(compareBy({ it.hit.program.startTime }, { it.entry?.item?.name ?: it.hit.channelName }))
            .asSequence()
            .filter { seenPrograms.add(programDedupeKey(it)) }
            .take(SearchConstants.PROGRAMS_LIMIT)
            .map(::toProgramItem)
            .toList()
    }

    private suspend fun collectPlaylistCandidates(
        playlist: PlaylistEntity,
        entriesByRef: Map<EpgChannelRef, List<TvGuideChannelEntry>>,
        normalizedQuery: String,
        minEndTime: Long,
        matched: MutableList<ProgramCandidate>,
        unmatched: MutableList<ProgramCandidate>
    ) {
        for (sourceId in tvEpgService.searchableSourceIds(playlist.id)) {
            var offset = 0
            var examined = 0
            var matchedInSource = 0
            for (pageSize in PROGRAM_SCAN_PAGE_SIZES) {
                val hits = searchProgramsPage(sourceId, normalizedQuery, pageSize, offset, minEndTime)
                if (hits.isEmpty()) break
                hits.forEach { hit ->
                    val entries = entriesByRef[EpgChannelRef(hit.sourceId, hit.channelId)]
                    if (!entries.isNullOrEmpty()) {
                        entries.forEach { matched += ProgramCandidate(hit, it, playlist) }
                        matchedInSource++
                    } else if (unmatched.size < SearchConstants.PROGRAMS_LIMIT) {
                        unmatched += ProgramCandidate(hit, null, playlist)
                    }
                }
                examined += hits.size
                offset += hits.size
                // Tramo incompleto = la fuente no tiene más aciertos; cupo cubierto = los
                // siguientes serían todos posteriores (orden de endTime) y no entrarían en el corte.
                if (hits.size < pageSize || matchedInSource >= SearchConstants.PROGRAMS_LIMIT) break
            }
            TramaLog.d(
                TAG,
                "searchPrograms playlist=${playlist.id} source=$sourceId examined=$examined " +
                    "matchedHits=$matchedInSource"
            )
        }
    }

    /**
     * Room 2.8 no interrumpe una consulta en marcha al cancelar la corrutina (`performSuspending`
     * + `step()`, sin señal de cancelación): tecleando rápido, las búsquedas de las letras
     * anteriores seguían barriendo el índice EPG hasta el final, ocupando conexiones y disco
     * mientras la búsqueda buena esperaba. Con el mutex solo hay UNA consulta de programas en
     * marcha; las búsquedas viejas que aún esperan turno ven su cancelación (`withLock` es
     * cancelable y se vuelve a comprobar al entrar) y no llegan a lanzar su SQL.
     */
    private suspend fun searchProgramsPage(
        sourceId: Long,
        normalizedQuery: String,
        limit: Int,
        offset: Int,
        minEndTime: Long
    ): List<EpgRoomEngine.ProgramSearchHit> = programQueryMutex.withLock {
        currentCoroutineContext().ensureActive()
        tvEpgService.searchProgramsInSource(sourceId, normalizedQuery, limit, offset, minEndTime)
    }

    private fun toProgramItem(candidate: ProgramCandidate): ProgramItem {
        val hit = candidate.hit
        val entry = candidate.entry
        val optionsKey = entry?.let { ChannelOptionsKey.build(it.playlistId, it.item, resolvedUrl = null) }.orEmpty()
        val logo = programLogo(candidate)
        return SearchDisplayMapper.toProgramItem(
            hit = hit,
            channelLogoUrl = logo,
            channelName = entry?.item?.name ?: hit.channelName,
            entry = entry,
            playlist = candidate.playlist,
            optionsKey = optionsKey
        )
    }

    /**
     * Logo del resultado. Con "logos de la lista primero" (el valor por defecto) manda el canal DEL
     * USUARIO: si no tiene logo, se devuelve vacío y la UI pinta `image_not_found`. Antes se caía
     * siempre al icono del canal EPG -- y como varios canales de la lista pueden compartir canal EPG
     * (mismo tvg-id), un canal sin logo aparecía con el logo de OTRO canal, como si fuera ese. El
     * icono EPG solo se usa si la lista está configurada con "logos de la EPG primero", o si el
     * acierto no corresponde a ningún canal del usuario (ahí el canal EPG es lo único que hay).
     */
    private fun programLogo(candidate: ProgramCandidate): String {
        val epgIcon = candidate.hit.channelIconUrl?.trim().orEmpty()
        val entry = candidate.entry ?: return epgIcon
        val playlistLogo = entry.item.logo?.trim().orEmpty()
        return when (candidate.playlist.logoPriority) {
            LogoPriority.EPG_FIRST -> epgIcon.ifBlank { playlistLogo }
            LogoPriority.PLAYLIST_FIRST -> playlistLogo
        }
    }

    /** Con canal: el mismo programa en DOS canales del usuario son dos resultados legítimos (puede
     *  ver cualquiera de los dos). Sin canal: se agrupa por canal EPG, como antes. */
    private fun programDedupeKey(candidate: ProgramCandidate): String {
        val hit = candidate.hit
        val channelKey = candidate.entry
            ?.let { ChannelKeyResolver.compositeKey(it.playlistId, it.item) }
            ?: "${hit.sourceId}:${hit.channelId}"
        return "$channelKey:${hit.program.startTime}:${hit.program.name}"
    }

    private companion object {
        private const val TAG = "SearchRepository"
        private const val INDEX_BUILD_ATTEMPTS = 2

        /**
         * Aciertos que se examinan por fuente EPG, en tramos: el primero cubre lo habitual; el
         * segundo solo se pide si el primero vino lleno y aún faltan resultados con canal (término
         * muy común, acaparado por canales que el usuario no tiene). Tope total acotado a propósito:
         * cada tramo con `offset` vuelve a recorrer los anteriores.
         */
        private val PROGRAM_SCAN_PAGE_SIZES = intArrayOf(300, 1500)
    }
}

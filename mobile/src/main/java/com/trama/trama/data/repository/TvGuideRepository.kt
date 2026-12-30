package com.trama.trama.data.repository

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.local.mapper.toAnalyzedItem
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.orderCategoriesBySavedIds
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.data.model.tv.TvGuideStructure
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Estructura (categorías) y canales de la guía TV — Room como única fuente, sin snapshot
 * completo en memoria. Las
 * categorías se cachean (baratas: no incluyen canales); los canales se piden por página con
 * [loadChannelsPage], respaldada por consultas Room con `LIMIT`/`OFFSET`
 * (`ChannelDao.getByCategories`/`getByPlaylist`, ya soportaban paginación real, solo no se
 * usaban así) — nunca se materializan todos los canales seleccionados de una vez salvo que un
 * llamador lo pida explícitamente ([loadAllChannelEntries], usado por el zapeo y por la
 * resolución de EPG cuando no se navega desde la guía), y en ese caso se construye al vuelo
 * leyendo Room por lotes, sin quedar cacheado indefinidamente.
 */
class TvGuideRepository(
    private val playlistRepository: PlaylistRepository,
    private val channelDao: ChannelDao
) {

    private data class CategoryResolution(
        val playlistId: Long,
        val lookupKeys: List<String>
    )

    @Volatile
    private var structureCache: TvGuideStructure? = null

    @Volatile
    private var resolutionCache: Map<String, CategoryResolution> = emptyMap()

    private val structureMutex = Mutex()

    data class ChannelsPage(
        val entries: List<TvGuideChannelEntry>,
        val hasMore: Boolean,
        /** Trama (H1): cursor opaco para pedir la siguiente página -- `null` si `hasMore` es
         *  `false`. Pasar tal cual a la siguiente llamada de [loadChannelsPage]. */
        val nextCursor: TvGuideChannelCursor? = null
    )

    suspend fun loadStructure(forceRefresh: Boolean = false): TvGuideStructure = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            structureCache?.let { return@withContext it }
        }
        structureMutex.withLock {
            if (!forceRefresh) {
                structureCache?.let { return@withLock it }
            }
            val (structure, resolutions) = buildStructureInternal()
            structureCache = structure
            resolutionCache = resolutions
            structure
        }
    }

    fun invalidateCache() {
        structureCache = null
        resolutionCache = emptyMap()
    }

    /**
     * Una página de canales de una categoría concreta, o de "todos los canales"
     * ([TvGuideConstants.ALL_CHANNELS_ID]). `cursor` nulo pide la primera página; para las
     * siguientes, pasar tal cual el `nextCursor` de la página anterior de la MISMA categoría (un
     * cambio de categoría debe volver a empezar con `cursor = null`).
     *
     * Trama (H1): antes se paginaba por `offset` -- para "todos los canales" eso reiniciaba el
     * recorrido completo desde el principio en cada página (ver el cambio en
     * [streamHomeChannelEntries]/[collectChannelEntries], que ya no se usan aquí), coste O(n²)
     * para recorrer un catálogo de n canales. Ahora se pagina por CLAVE (keyset/seek,
     * `listOrder`/`rowId`): cada página retoma exactamente donde terminó la anterior, sin volver
     * a tocar playlists/categorías/canales ya completamente servidos.
     */
    suspend fun loadChannelsPage(
        categoryId: String,
        cursor: TvGuideChannelCursor?,
        limit: Int
    ): ChannelsPage = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext ChannelsPage(emptyList(), false, null)
        // Fase 2 auditoría rendimiento EPG (punto 12: tiempo de consultas Room de la guía) --
        // no existía instrumentación para esta consulta, a diferencia de las de EpgRoomEngine.
        val queryStart = EpgMetrics.now()
        val startCursor = cursor ?: TvGuideChannelCursor.START

        if (categoryId == TvGuideConstants.ALL_CHANNELS_ID) {
            val (entries, nextCursor) = loadAllChannelsPage(startCursor, limit)
            EpgMetrics.log(
                "GUIDE_TIMING", EpgMetrics.elapsedMs(queryStart),
                "phase" to "loadChannelsPage", "category" to categoryId,
                "limit" to limit, "fetched" to entries.size, "hasMore" to (nextCursor != null)
            )
            return@withContext ChannelsPage(entries = entries, hasMore = nextCursor != null, nextCursor = nextCursor)
        }

        loadStructure()
        val resolution = resolutionCache[categoryId] ?: return@withContext ChannelsPage(emptyList(), false, null)
        val playlistName = structureCache?.playlistNames?.get(resolution.playlistId).orEmpty()

        val rows = channelDao.getByCategoriesIgnoreCaseAfter(
            resolution.playlistId, resolution.lookupKeys,
            startCursor.afterListOrder, startCursor.afterRowId, limit + 1
        )
        val page = rows.take(limit)
        val entries = page.map { channel ->
            TvGuideChannelEntry(
                item = channel.toAnalyzedItem(),
                playlistId = resolution.playlistId,
                playlistName = playlistName,
                categoryKey = categoryId
            )
        }
        val hasMoreRows = rows.size > limit
        val nextCursor = if (hasMoreRows) {
            page.lastOrNull()?.let { TvGuideChannelCursor(0, 0, it.listOrder, it.rowId, emptySet()) }
        } else {
            null
        }
        EpgMetrics.log(
            "GUIDE_TIMING", EpgMetrics.elapsedMs(queryStart),
            "phase" to "loadChannelsPage", "category" to categoryId,
            "limit" to limit, "fetched" to rows.size
        )
        ChannelsPage(entries = entries, hasMore = hasMoreRows, nextCursor = nextCursor)
    }

    /** Trama (H1): recorrido reanudable de "Todos los canales" -- construye el plan de
     *  playlists/categorías (barato: acotado por nº de playlists/categorías, no por nº de
     *  canales) y delega el recorrido en sí, con deduplicación, a [pageAllChannels] (función pura,
     *  ver [TvGuideAllChannelsPager.kt][com.trama.trama.data.repository.pageAllChannels] para el
     *  porqué). */
    private suspend fun loadAllChannelsPage(
        cursor: TvGuideChannelCursor,
        limit: Int
    ): Pair<List<TvGuideChannelEntry>, TvGuideChannelCursor?> {
        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeTv }
        val plan = playlists.mapNotNull { buildPlaylistPlan(it) }
        val useCompositeKeys = plan.size >= 2
        val fetcher = TvGuideCategoryChannelFetcher { playlistId, filterIds, afterListOrder, afterRowId, batchLimit ->
            channelDao.getByCategoriesIgnoreCaseAfter(playlistId, filterIds, afterListOrder, afterRowId, batchLimit)
                .map { TvGuideChannelRow(it.toAnalyzedItem(), it.listOrder, it.rowId) }
        }
        return pageAllChannels(plan, cursor, limit, useCompositeKeys, fetcher) { _, error ->
            TramaLog.w(TAG, "Omitiendo categoría al paginar guía TV", error)
        }
    }

    /** Plan de UNA playlist para [loadAllChannelsPage]: sus categorías seleccionadas, ya
     *  ordenadas y con las claves de filtro resueltas -- mismo cálculo que ya hacía
     *  [collectChannelEntries]/[buildStructureInternal], reutilizado tal cual. */
    private suspend fun buildPlaylistPlan(playlist: PlaylistEntity): TvGuidePlaylistPlan? {
        return try {
            val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
            val availableCategories = availableLiveCategories(stored, playlist.id)
            val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories)
            if (selectedIds.isEmpty()) return null

            val orderedCategories = orderCategoriesBySavedIds(availableCategories, stored.liveOrder())
                .filter { it.id in selectedIds }
            if (orderedCategories.isEmpty()) return null

            TvGuidePlaylistPlan(
                playlistId = playlist.id,
                playlistName = playlist.name,
                categories = orderedCategories.map { TvGuideCategoryPlan(categoryFilterIds(it).toList()) }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TramaLog.w(TAG, "Omitiendo lista ${playlist.id} al construir plan de guía TV", e)
            null
        }
    }

    /**
     * Todos los canales seleccionados, deduplicados y en el mismo orden que vería la guía en
     * "Todos los canales" — para quien realmente necesita la lista completa (zapeo, resolución
     * de un canal reproducido fuera de la guía, búsqueda de programas). Se construye leyendo Room
     * por lotes en una única pasada; no queda cacheada, así que no vive en memoria más tiempo del
     * necesario.
     *
     * Antes pedía páginas sucesivas a [streamHomeChannelEntries] con `offset` creciente — pero esa
     * función no mantiene cursor entre llamadas: cada página volvía a recorrer desde el principio
     * todas las playlists/categorías/canales para descartar los primeros `offset` en memoria
     * (`skipped < offset`). Con cientos de miles de canales eso es coste O(n²/tamañoPágina): la
     * búsqueda de programas y la resolución de canal en el reproductor podían tardar minutos o no
     * terminar nunca. Aquí se recorre todo en un único paso, sin reiniciar nada entre lotes.
     *
     * [playlistIds], si se indica, acota el recorrido a esas playlists — para quien ya sabe de
     * antemano que el resto no puede aportar nada (p. ej. búsqueda de programas: una playlist sin
     * ninguna fuente EPG habilitada nunca tendrá resultados, así que ni merece la pena recorrer
     * sus canales).
     */
    suspend fun loadAllChannelEntries(playlistIds: Set<Long>? = null): List<TvGuideChannelEntry> =
        withContext(Dispatchers.IO) {
            val loadToken = CatalogLoadSupervisor.captureToken()
            CatalogLoadSupervisor.ensureActive(loadToken)

            val playlists = playlistRepository.getEnabledPlaylists()
                .filter { it.includeTv && (playlistIds == null || it.id in playlistIds) }
            if (playlists.isEmpty()) return@withContext emptyList()

            // Cada playlist se recorre de forma independiente (Room paginado por dentro, vía
            // forEachCachedChannel) hasta el merge final -- con varias listas activas a la vez,
            // recorrerlas una detrás de otra multiplica el tiempo total por el número de listas
            // aunque cada una en sí sea O(n). Con catálogos de miles de canales repartidos en
            // varias listas eso es la diferencia entre "unos segundos" y "no termina nunca" en la
            // práctica. Traerlas en paralelo (independientes entre sí, sin overlap de claves hasta
            // el merge) y deduplicar después, preservando el orden de playlists para el desempate
            // (la primera que trae una clave gana, igual que en el recorrido secuencial de antes).
            val perPlaylistEntries = playlists.map { playlist ->
                async { collectPlaylistEntries(loadToken, playlist) }
            }.awaitAll()

            val useCompositeKeys = playlists.size >= 2
            val seenKeys = linkedSetOf<String>()
            val merged = ArrayList<TvGuideChannelEntry>()
            perPlaylistEntries.forEachIndexed { index, entries ->
                val playlist = playlists[index]
                entries.forEach { entry ->
                    val dedupeKey = if (useCompositeKeys) {
                        "${playlist.id}:${ChannelKeyResolver.itemKey(entry.item)}"
                    } else {
                        ChannelKeyResolver.itemKey(entry.item)
                    }
                    if (seenKeys.add(dedupeKey)) merged += entry
                }
            }
            merged
        }

    /** Todos los canales de una playlist (categorías seleccionadas), sin deduplicar entre listas
     *  -- eso lo hace el llamador ([loadAllChannelEntries]) al fusionar el resultado de todas. */
    private suspend fun collectPlaylistEntries(
        loadToken: Int,
        playlist: PlaylistEntity
    ): List<TvGuideChannelEntry> {
        val entries = ArrayList<TvGuideChannelEntry>()
        try {
            CatalogLoadSupervisor.ensureActive(loadToken)
            val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
            val availableCategories = availableLiveCategories(stored, playlist.id)
            val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories)
            if (selectedIds.isEmpty()) return entries

            val orderedCategories = orderCategoriesBySavedIds(
                availableCategories,
                stored.liveOrder()
            ).filter { it.id in selectedIds }

            for (category in orderedCategories) {
                CatalogLoadSupervisor.ensureActive(loadToken)
                var scanned = 0
                playlistRepository.forEachCachedChannel(
                    playlist.id,
                    categoryFilterIds(category)
                ) { channel ->
                    if (scanned++ % 64 == 0) CatalogLoadSupervisor.ensureActive(loadToken)
                    entries += TvGuideChannelEntry(
                        item = channel,
                        playlistId = playlist.id,
                        playlistName = playlist.name,
                        categoryKey = TvGuideConstants.ALL_CHANNELS_ID
                    )
                    true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TramaLog.w(TAG, "Omitiendo lista ${playlist.id} en guía TV", e)
        }
        return entries
    }

    private suspend fun buildStructureInternal(): Pair<TvGuideStructure, Map<String, CategoryResolution>> = coroutineScope {
        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeTv }
        val playlistNames = playlists.associate { it.id to it.name }
        val cacheKey = PlaylistCacheKeyBuilder.build(playlists)

        data class PlaylistCategoryContribution(
            val playlistId: Long,
            val categories: List<PlaylistCategoryItem>
        )

        // Cada playlist es independiente hasta el merge de más abajo (mismo criterio que
        // loadAllChannelEntries/collectPlaylistEntries): recorrerlas una detrás de otra multiplica
        // el tiempo total por el número de listas aunque cada una sea rápida por sí sola. Con
        // varias listas activas a la vez eso es la diferencia entre "instantáneo" y "un rato" en la
        // práctica. `awaitAll()` conserva el orden de `playlists`, no el de finalización.
        val contributions = playlists.map { playlist ->
            async {
                try {
                    val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
                    val availableCategories = availableLiveCategories(stored, playlist.id)
                    val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories)
                    if (selectedIds.isEmpty()) return@async null

                    val orderedSelectedCategories = orderCategoriesBySavedIds(
                        availableCategories,
                        stored.liveOrder()
                    ).filter { it.id in selectedIds }
                    if (orderedSelectedCategories.isEmpty()) return@async null

                    PlaylistCategoryContribution(playlist.id, orderedSelectedCategories)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TramaLog.w(TAG, "Omitiendo lista ${playlist.id} al construir categorías de guía TV", e)
                    null
                }
            }
        }.awaitAll().filterNotNull()

        val multiPlaylist = playlists.size >= 2

        // Una sola consulta POR PLAYLIST (no por categoría candidata): antes, comprobar "¿esta
        // categoría tiene canales?" llamaba a getByCategoriesIgnoreCase por cada categoría, cientos
        // de idas y vueltas seriadas a Room con listas grandes de categorías (ver
        // ChannelDao.distinctCategoryKeysLowercase). Ahora se resuelve en memoria contra el
        // resultado de esa única consulta -- y, como las de arriba, en paralelo por playlist.
        val categoryKeysByPlaylist = contributions.map { contribution ->
            async { contribution.playlistId to channelDao.distinctCategoryKeysLowercase(contribution.playlistId).toHashSet() }
        }.awaitAll().toMap()

        val categories = mutableListOf<TvGuideCategory>()
        val resolutions = linkedMapOf<String, CategoryResolution>()
        val contributingPlaylistIds = mutableSetOf<Long>()

        contributions.forEach { contribution ->
            val availableKeys = categoryKeysByPlaylist[contribution.playlistId].orEmpty()
            contribution.categories.forEach { categoryItem ->
                val storageKey = categoryStorageKey(contribution.playlistId, categoryItem.id, multiPlaylist)
                if (storageKey in resolutions) return@forEach

                val lookupKeys = listOfNotNull(
                    categoryItem.id.takeIf { it.isNotBlank() },
                    categoryItem.name.trim().takeIf { it.isNotBlank() },
                    categoryItem.name.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
                ).distinct()

                // Igual que el sistema anterior: una categoría seleccionada sin ningún canal
                // real no aparece como pestaña.
                val hasChannels = lookupKeys.any { it.lowercase(Locale.ROOT) in availableKeys }
                if (!hasChannels) return@forEach

                categories += TvGuideCategory(
                    id = storageKey,
                    name = categoryItem.name.ifBlank { categoryItem.id },
                    sourceCategoryId = categoryItem.id,
                    playlistId = contribution.playlistId.takeIf { multiPlaylist }
                )
                resolutions[storageKey] = CategoryResolution(
                    playlistId = contribution.playlistId,
                    lookupKeys = lookupKeys
                )
                contributingPlaylistIds += contribution.playlistId
            }
        }

        val showPlaylistLabels = multiPlaylist && contributingPlaylistIds.size >= 2

        val visibleCategories = buildList {
            add(
                TvGuideCategory(
                    id = TvGuideConstants.ALL_CHANNELS_ID,
                    name = "",
                    sourceCategoryId = TvGuideConstants.ALL_CHANNELS_ID,
                    playlistId = null
                )
            )
            addAll(categories)
        }

        val structure = TvGuideStructure(
            categories = visibleCategories,
            playlistNames = playlistNames,
            showPlaylistLabels = showPlaylistLabels,
            cacheKey = cacheKey
        )
        structure to resolutions
    }

    private suspend fun availableLiveCategories(
        stored: StoredCategorySelection,
        playlistId: Long
    ): List<PlaylistCategoryItem> {
        if (stored.catalog.live.isNotEmpty()) return stored.catalog.live
        return playlistRepository.loadCategoriesForKind(playlistId, CategoryKind.LIVE)
    }

    private fun effectiveSelectedCategoryIds(
        stored: StoredCategorySelection,
        available: List<PlaylistCategoryItem>
    ): Set<String> {
        if (available.isEmpty()) return emptySet()

        val selection = stored.selection.live
        val displayOrder = stored.displayOrder.live

        if (selection.isEmpty() && displayOrder.isEmpty()) {
            return available.map { it.id }.toSet()
        }
        if (selection.isEmpty()) return emptySet()

        val availableIds = available.map { it.id }.toSet()
        return selection.filter { it in availableIds }.toSet()
    }

    private fun categoryStorageKey(
        playlistId: Long,
        sourceCategoryId: String,
        useCompositeKeys: Boolean
    ): String {
        return if (useCompositeKeys) "$playlistId:$sourceCategoryId" else sourceCategoryId
    }

    /**
     * Carga canales sin construir ninguna estructura completa en memoria: recorre las listas en
     * streaming (Room, por categoría) y devuelve solo la ventana solicitada. Usado por el
     * slider de Home y, vía [loadChannelsPage]/[loadAllChannelEntries], por la guía TV.
     */
    suspend fun streamHomeChannelEntries(
        offset: Int,
        limit: Int
    ): List<TvGuideChannelEntry> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()

        val loadToken = CatalogLoadSupervisor.captureToken()
        CatalogLoadSupervisor.ensureActive(loadToken)

        val result = ArrayList<TvGuideChannelEntry>(limit)
        var skipped = 0
        collectChannelEntries(loadToken, playlistIds = null) { entry ->
            if (skipped < offset) {
                skipped++
                return@collectChannelEntries true
            }
            result += entry
            result.size < limit
        }
        result
    }

    /**
     * Recorrido secuencial usado por [streamHomeChannelEntries]: itera playlists → categorías
     * seleccionadas → canales (Room paginado por dentro, vía
     * [com.trama.trama.data.repository.PlaylistRepository.forEachCachedChannel]), deduplicando por
     * clave compuesta. [onEntry] devuelve `true` para seguir recorriendo o `false` para detenerse
     * ya (ventana completa) — nunca se reinicia el recorrido a mitad de llamada. [playlistIds]
     * nulo recorre todas las playlists con TV activada; si se indica, acota a esas.
     *
     * [loadAllChannelEntries] NO usa esto: como no necesita parar a mitad (siempre quiere el
     * catálogo entero), trae cada playlist en paralelo vía [collectPlaylistEntries] en vez de
     * recorrerlas una detrás de otra — con varias listas activas de miles de canales, la diferencia
     * de tiempo total es significativa.
     */
    private suspend fun collectChannelEntries(
        loadToken: Int,
        playlistIds: Set<Long>?,
        onEntry: (TvGuideChannelEntry) -> Boolean
    ) {
        val playlists = playlistRepository.getEnabledPlaylists()
            .filter { it.includeTv && (playlistIds == null || it.id in playlistIds) }
        if (playlists.isEmpty()) return

        val playlistNames = playlists.associate { it.id to it.name }
        val useCompositeKeys = playlists.size >= 2
        val seenKeys = linkedSetOf<String>()
        var done = false

        for (playlist in playlists) {
            if (done) break
            try {
                CatalogLoadSupervisor.ensureActive(loadToken)
                val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
                val availableCategories = availableLiveCategories(stored, playlist.id)
                val selectedIds = effectiveSelectedCategoryIds(stored, availableCategories)
                if (selectedIds.isEmpty()) continue

                val orderedCategories = orderCategoriesBySavedIds(
                    availableCategories,
                    stored.liveOrder()
                ).filter { it.id in selectedIds }

                for (category in orderedCategories) {
                    if (done) break
                    CatalogLoadSupervisor.ensureActive(loadToken)
                    var scanned = 0
                    playlistRepository.forEachCachedChannel(
                        playlist.id,
                        categoryFilterIds(category)
                    ) { channel ->
                        if (scanned++ % 64 == 0) CatalogLoadSupervisor.ensureActive(loadToken)

                        val dedupeKey = if (useCompositeKeys) {
                            "${playlist.id}:${ChannelKeyResolver.itemKey(channel)}"
                        } else {
                            ChannelKeyResolver.itemKey(channel)
                        }
                        if (!seenKeys.add(dedupeKey)) return@forEachCachedChannel true

                        val entry = TvGuideChannelEntry(
                            item = channel,
                            playlistId = playlist.id,
                            playlistName = playlistNames[playlist.id].orEmpty(),
                            categoryKey = TvGuideConstants.ALL_CHANNELS_ID
                        )
                        // Ver el comentario de forEachCachedChannel: devolver false aquí ahora sí
                        // detiene también las siguientes páginas Room de esta categoría/playlist,
                        // no solo el resto del bucle en memoria (antes streamHomeChannelEntries
                        // seguía pagando el recorrido completo aunque onEntry ya hubiera pedido
                        // parar al llegar al límite de la página).
                        val shouldContinue = onEntry(entry)
                        if (!shouldContinue) done = true
                        shouldContinue
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TramaLog.w(TAG, "Omitiendo lista ${playlist.id} en guía TV", e)
            }
        }
    }

    private fun categoryFilterIds(category: PlaylistCategoryItem): Set<String> {
        return buildSet {
            add(category.id)
            val name = category.name.trim()
            if (name.isNotEmpty()) add(name)
        }
    }

    companion object {
        private const val TAG = "TvGuideRepository"
    }
}

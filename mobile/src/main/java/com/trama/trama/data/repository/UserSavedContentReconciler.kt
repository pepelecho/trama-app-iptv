package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.MyListDao
import com.trama.trama.data.local.dao.WatchHistoryDao
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.entities.WatchHistoryEntryEntity
import com.trama.trama.data.local.enums.MyListEntryType
import com.trama.trama.data.mapper.toCatalogItem
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import com.trama.trama.player.ActivePlaybackRegistry
import org.json.JSONObject

/**
 * Mantiene historial y Mi lista alineados con las playlists activas:
 * elimina entradas huérfanas y deduplica títulos repetidos.
 */
class UserSavedContentReconciler(
    private val playlistRepository: PlaylistRepository,
    private val watchHistoryRepository: WatchHistoryRepository,
    private val myListRepository: MyListRepository,
    private val watchHistoryDao: WatchHistoryDao,
    private val myListDao: MyListDao,
    private val scope: CoroutineScope
) {

    private val reconcileMutex = Mutex()
    private var scheduledJob: Job? = null

    /**
     * Programa la reconciliación cediendo el paso a la reproducción: espera a que no haya ningún
     * reproductor en primer plano ([ActivePlaybackRegistry.awaitIdle]) y, si uno arranca a mitad,
     * la aborta y la vuelve a intentar más tarde. Recorre el catálogo entero (decenas de miles de
     * filas, 13 s en el Streamer) y competía con el arranque del vídeo por CPU y memoria.
     */
    fun scheduleReconcile() {
        scheduledJob?.cancel()
        scheduledJob = scope.launch {
            var attempts = 0
            while (true) {
                ActivePlaybackRegistry.awaitIdle()
                val completed = runCatching { reconcileAll() }
                    .onFailure { TramaLog.w(TAG, "No se pudo reconciliar historial y Mi lista", it) }
                    .getOrDefault(true)
                if (completed || ++attempts >= MAX_PLAYBACK_YIELD_RETRIES) return@launch
                TramaLog.d(TAG, "Reconciliación aplazada: reproducción en curso (intento $attempts)")
                delay(RETRY_AFTER_PLAYBACK_MS)
            }
        }
    }

    /**
     * @return `false` si se abortó porque empezó una reproducción a mitad (el trabajo ya hecho se
     *   descarta; nada se ha escrito todavía cuando se comprueba). `true` si terminó.
     */
    suspend fun reconcileAll(): Boolean = withContext(Dispatchers.IO) {
        reconcileMutex.withLock {
            val reconcileStartedAt = CatalogDebugLog.now()
            CatalogDebugLog.catalog("RECONCILE start")
            try {
                reconcileAllLocked()
                true
            } catch (_: PlaybackStartedException) {
                CatalogDebugLog.catalog("RECONCILE aborted: playback active")
                false
            } finally {
                CatalogDebugLog.catalog("RECONCILE end durationMs=${CatalogDebugLog.elapsedMs(reconcileStartedAt)}")
            }
        }
    }

    /** Lanzada desde los bucles pesados si arranca una reproducción; se captura en [reconcileAll]. */
    private class PlaybackStartedException : RuntimeException()

    private fun yieldToPlayback() {
        if (ActivePlaybackRegistry.isActive()) throw PlaybackStartedException()
    }

    private suspend fun reconcileAllLocked() {
        run {
            val playlists = playlistRepository.getEnabledPlaylists()
            val playlistIds = playlists.map { it.id }.toSet()
            // Playlists habilitadas cuya caché de catálogo todavía no existe (recién restauradas
            // desde un backup, o una importación en curso) — nunca puede haber una coincidencia
            // real contra ellas todavía, así que sus entradas de historial/Mi Lista deben
            // preservarse tal cual en vez de tratarse como huérfanas, hasta que se sincronicen y
            // este reconciliador vuelva a correr (ver PlaylistRefreshJobStore.startRefresh ->
            // invalidateForPlaylistRefresh -> scheduleReconcile).
            // `lastUpdate == null` = primera importación sin terminar: su catálogo se publica por
            // fases (ver PlaylistRefreshService) y YA tiene filas, pero está a medias; purgar contra
            // él borraría lo guardado de los tipos de contenido que aún no han llegado.
            val pendingSyncPlaylistIds = playlists
                .filter { it.lastUpdate == null || playlistRepository.isPlaylistCacheInaccessible(it.id) }
                .map { it.id }
                .toSet()
            val indexes = buildPlaylistIndexes(playlists)

            // Último punto de salida antes de escribir nada: si una reproducción ha empezado
            // mientras se construían los índices, se aplaza entera (ver scheduleReconcile).
            yieldToPlayback()
            reconcileWatchHistory(playlistIds, pendingSyncPlaylistIds, indexes)
            reconcileMyList(playlistIds, pendingSyncPlaylistIds, indexes)
        }
    }

    private suspend fun reconcileWatchHistory(
        activePlaylistIds: Set<Long>,
        pendingSyncPlaylistIds: Set<Long>,
        indexes: Map<Long, PlaylistContentIndex>
    ) {
        val entries = watchHistoryDao.getAll()
        if (entries.isEmpty()) return

        val preserveKeys = mutableSetOf<String>()
        val removalReasons = mutableMapOf<String, String>()
        val validated = entries.mapNotNull { entry ->
            val resolved = validateEntry(
                entry.itemKey, entry.payloadJson, activePlaylistIds, pendingSyncPlaylistIds, indexes,
                preserveKeys, removalReasons
            ) ?: return@mapNotNull null
            val item = resolved.second
            val resolvedItem = resolved.first
            ValidatedEntry(
                oldKey = entry.itemKey,
                newKey = watchHistoryKey(resolvedItem),
                item = mergeWatchProgress(resolvedItem, item),
                timestamp = entry.watchedAt
            )
        }

        val deduped = dedupeEntries(validated) { it.timestamp }
        applyWatchHistoryChanges(entries, deduped, preserveKeys, removalReasons)
    }

    private suspend fun reconcileMyList(
        activePlaylistIds: Set<Long>,
        pendingSyncPlaylistIds: Set<Long>,
        indexes: Map<Long, PlaylistContentIndex>
    ) {
        val entries = myListDao.getByType(MyListEntryType.MOVIE) +
            myListDao.getByType(MyListEntryType.SERIES)
        if (entries.isEmpty()) return

        val preserveKeys = mutableSetOf<String>()
        val removalReasons = mutableMapOf<String, String>()
        val validated = entries.mapNotNull { entry ->
            val resolved = validateEntry(
                entry.itemKey, entry.payloadJson, activePlaylistIds, pendingSyncPlaylistIds, indexes,
                preserveKeys, removalReasons
            ) ?: return@mapNotNull null
            val item = resolved.second
            val resolvedItem = resolved.first
            ValidatedEntry(
                oldKey = entry.itemKey,
                newKey = myListKey(resolvedItem),
                item = mergeListMetadata(resolvedItem, item),
                timestamp = entry.addedAt
            )
        }

        val deduped = dedupeEntries(validated) { it.timestamp }
        applyMyListChanges(entries, deduped, preserveKeys, removalReasons)
    }

    private suspend fun applyWatchHistoryChanges(
        originalEntries: List<WatchHistoryEntryEntity>,
        deduped: List<ValidatedEntry>,
        preserveKeys: Set<String>,
        removalReasons: Map<String, String>
    ) {
        val survivingKeys = deduped.map { it.newKey }.toSet() + preserveKeys
        val keysToRemove = originalEntries
            .map { it.itemKey }
            .filter { it !in survivingKeys }
            .distinct()

        var changed = keysToRemove.isNotEmpty()
        if (keysToRemove.isNotEmpty()) {
            logRemovals("Historial", keysToRemove, deduped, removalReasons)
            watchHistoryDao.deleteByKeys(keysToRemove)
        }

        deduped.forEach { entry ->
            val existing = watchHistoryDao.getByKey(entry.newKey)
            val payloadJson = entry.item.encodeJson().toString()
            val needsWrite = existing == null ||
                existing.itemKey != entry.oldKey ||
                existing.payloadJson != payloadJson ||
                existing.watchedAt != entry.timestamp
            if (needsWrite) {
                if (entry.oldKey != entry.newKey) {
                    watchHistoryDao.deleteByKey(entry.oldKey)
                }
                watchHistoryDao.upsert(
                    WatchHistoryEntryEntity(
                        itemKey = entry.newKey,
                        payloadJson = payloadJson,
                        watchedAt = entry.timestamp
                    )
                )
                changed = true
            }
        }

        if (changed) {
            watchHistoryRepository.onReconciled()
        }
    }

    private suspend fun applyMyListChanges(
        originalEntries: List<MyListEntryEntity>,
        deduped: List<ValidatedEntry>,
        preserveKeys: Set<String>,
        removalReasons: Map<String, String>
    ) {
        val survivingKeys = deduped.map { it.newKey }.toSet() + preserveKeys
        val keysToRemove = originalEntries
            .map { it.itemKey }
            .filter { it !in survivingKeys }
            .distinct()

        var changed = keysToRemove.isNotEmpty()
        if (keysToRemove.isNotEmpty()) {
            logRemovals("Mi lista", keysToRemove, deduped, removalReasons)
            myListDao.deleteByKeys(keysToRemove)
        }

        deduped.forEach { entry ->
            val payloadJson = entry.item.encodeJson().toString()
            val original = originalEntries.firstOrNull { it.itemKey == entry.oldKey }
            val entryType = original?.entryType ?: entry.item.kind.toEntryType()
            val needsWrite = original == null ||
                entry.oldKey != entry.newKey ||
                original.payloadJson != payloadJson ||
                original.addedAt != entry.timestamp
            if (needsWrite) {
                if (entry.oldKey != entry.newKey) {
                    myListDao.deleteByKey(entry.oldKey)
                }
                myListDao.upsert(
                    MyListEntryEntity(
                        entryType = entryType,
                        itemKey = entry.newKey,
                        payloadJson = payloadJson,
                        addedAt = entry.timestamp
                    )
                )
                changed = true
            }
        }

        if (changed) {
            myListRepository.onReconciled()
        }
    }

    private fun resolveCatalogItem(
        item: CatalogItem,
        activePlaylistIds: Set<Long>,
        indexes: Map<Long, PlaylistContentIndex>
    ): CatalogItem? {
        if (item.kind != CatalogKind.MOVIES && item.kind != CatalogKind.SERIES) return null

        val preferredPlaylistId = item.playlistId?.takeIf { it > 0L }
        if (preferredPlaylistId != null) {
            resolveInPlaylist(item, preferredPlaylistId, activePlaylistIds, indexes)?.let { return it }
            // Su lista sigue activa y ahí no está: NO se busca en otras listas. Un identificador
            // numérico de un proveedor no significa nada en otro (la serie 150 de una lista no es
            // la 150 de otra) y un nombre igual tampoco lo garantiza; la entrada se conserva tal
            // cual (ver shouldPreserveUnresolved).
            if (preferredPlaylistId in activePlaylistIds) return null
        }

        // Su lista ya no existe (o la entrada es antigua y no la guarda): se intenta reubicar en
        // otra lista. Con lista de origen conocida, solo por NOMBRE, nunca por identificador.
        val allowIdMatch = preferredPlaylistId == null
        for ((playlistId, index) in indexes) {
            if (playlistId == preferredPlaylistId) continue
            resolveFromIndex(item, playlistId, index, allowIdMatch)?.let { return it }
        }
        return null
    }

    /**
     * Decodifica y resuelve una entrada guardada. `null` = no entra en la reconciliación: o se
     * conserva tal cual (queda en [preserveKeys]) o se va a borrar (motivo en [removalReasons]).
     * Devuelve (elemento del catálogo, elemento guardado).
     */
    private fun validateEntry(
        itemKey: String,
        payloadJson: String,
        activePlaylistIds: Set<Long>,
        pendingSyncPlaylistIds: Set<Long>,
        indexes: Map<Long, PlaylistContentIndex>,
        preserveKeys: MutableSet<String>,
        removalReasons: MutableMap<String, String>
    ): Pair<CatalogItem, CatalogItem>? {
        val item = decodeCatalogItem(payloadJson)
        if (item == null) {
            // Fila ilegible: no se ve en ninguna pantalla, pero tampoco se destruye a ciegas.
            preserveKeys += itemKey
            return null
        }
        val resolved = resolveCatalogItem(item, activePlaylistIds, indexes)
        if (resolved != null) return resolved to item
        // No está en el catálogo. Mientras su lista siga activa se conserva: que el proveedor
        // renombre o resuba un título, o que se deseleccione su categoría, no es motivo para
        // destruir el progreso del usuario. Solo se borra cuando la lista ya no existe o está
        // desactivada (y no se pudo reubicar en otra).
        val playlistId = item.playlistId?.takeIf { it > 0L }
        if (playlistId != null && (playlistId in activePlaylistIds || playlistId in pendingSyncPlaylistIds)) {
            preserveKeys += itemKey
        } else {
            removalReasons[itemKey] =
                "\"${item.name}\": su lista (${playlistId ?: "sin lista"}) ya no existe o está desactivada"
        }
        return null
    }

    /** Cada borrado queda en el registro, con el motivo. Un cambio de clave no es un borrado. */
    private fun logRemovals(
        what: String,
        keysToRemove: List<String>,
        deduped: List<ValidatedEntry>,
        removalReasons: Map<String, String>
    ) {
        val renamed = deduped.filter { it.oldKey != it.newKey }.associate { it.oldKey to it.newKey }
        keysToRemove.forEach { key ->
            val newKey = renamed[key]
            if (newKey != null) {
                TramaLog.d(TAG, "$what: la entrada $key pasa a ser $newKey (se conserva su contenido)")
            } else {
                TramaLog.w(
                    TAG,
                    "$what: SE BORRA la entrada $key -> " +
                        (removalReasons[key] ?: "duplicada de otra entrada más reciente del mismo contenido")
                )
            }
        }
    }

    private fun resolveInPlaylist(
        item: CatalogItem,
        playlistId: Long,
        activePlaylistIds: Set<Long>,
        indexes: Map<Long, PlaylistContentIndex>
    ): CatalogItem? {
        if (playlistId !in activePlaylistIds) return null
        return resolveFromIndex(item, playlistId, indexes[playlistId] ?: return null)
    }

    private fun resolveFromIndex(
        item: CatalogItem,
        playlistId: Long,
        index: PlaylistContentIndex,
        allowIdMatch: Boolean = true
    ): CatalogItem? = when (val match = index.findMatch(item, allowIdMatch)) {
        is CachedMatch.Movie -> match.item.toCatalogItem(playlistId)
        is CachedMatch.Series -> match.item.toCatalogItem(playlistId)
        null -> null
    }

    private suspend fun buildPlaylistIndexes(
        playlists: List<PlaylistEntity>
    ): Map<Long, PlaylistContentIndex> {
        val indexes = linkedMapOf<Long, PlaylistContentIndex>()
        for (playlist in playlists) {
            yieldToPlayback()
            if (!playlist.enabled || playlist.lastUpdate == null ||
                playlistRepository.isPlaylistCacheInaccessible(playlist.id)
            ) {
                continue
            }
            val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
            val vodCategories = stored.selection.vod.toSet().takeIf { it.isNotEmpty() }
            val seriesCategories = stored.selection.series.toSet().takeIf { it.isNotEmpty() }

            val movies = mutableListOf<AnalyzedItem>()
            val series = mutableListOf<AnalyzedSeries>()

            if (playlist.includeVod) {
                playlistRepository.forEachCachedMovie(playlist.id, vodCategories) { movies += it }
            }
            if (playlist.includeVod) {
                playlistRepository.forEachCachedSeries(
                    playlistId = playlist.id,
                    selectedCategoryIds = seriesCategories,
                    parseEpisodes = false
                ) { series += it }
            }

            if (movies.isNotEmpty() || series.isNotEmpty()) {
                indexes[playlist.id] = PlaylistContentIndex(movies, series)
            }
        }
        return indexes
    }

    private fun dedupeEntries(
        entries: List<ValidatedEntry>,
        timestampSelector: (ValidatedEntry) -> Long
    ): List<ValidatedEntry> {
        if (entries.size <= 1) return entries
        return entries
            .groupBy { contentIdentity(it.item) }
            .values
            .map { group -> group.maxWith(compareBy(timestampSelector).thenBy { it.newKey }) }
            .sortedByDescending { timestampSelector(it) }
    }

    private fun mergeWatchProgress(resolved: CatalogItem, stored: CatalogItem): CatalogItem =
        resolved.copy(
            // Una serie del catálogo no trae URL: la guardada es la del capítulo a reanudar.
            streamUrl = resolved.streamUrl ?: stored.streamUrl,
            progress = stored.progress,
            resumePositionMs = stored.resumePositionMs,
            resumeDurationMs = stored.resumeDurationMs,
            resumeSeason = stored.resumeSeason,
            resumeEpisode = stored.resumeEpisode,
            resumeEpisodeId = stored.resumeEpisodeId,
            resumeEpisodeTitle = stored.resumeEpisodeTitle,
            episodeProgressById = stored.episodeProgressById
        )

    private fun mergeListMetadata(resolved: CatalogItem, stored: CatalogItem): CatalogItem =
        mergeWatchProgress(resolved, stored)

    private fun decodeCatalogItem(payload: String): CatalogItem? =
        runCatching { CatalogItem.decodeJson(JSONObject(payload)) }
            .getOrNull()
            ?.takeIf { it.kind == CatalogKind.MOVIES || it.kind == CatalogKind.SERIES }

    private fun watchHistoryKey(item: CatalogItem): String =
        "${item.kind.name}:${item.playlistId ?: 0L}:${item.id}"

    private fun myListKey(item: CatalogItem): String =
        "${item.kind.name}:${item.id}:${item.playlistId ?: 0L}"

    /**
     * Identidad para deduplicar. Se calcula sobre el elemento YA resuelto contra el catálogo, cuyo
     * `id` es el canónico de su lista: dos entradas son la misma solo si acaban en el mismo
     * contenido de la misma lista. Antes se usaba el identificador numérico sin la lista (la serie
     * 150 de una lista "duplicaba" a la 150 de otra) o el nombre (dos películas distintas con el
     * mismo título), y la menos reciente perdía su historial.
     */
    private fun contentIdentity(item: CatalogItem): String =
        "${item.kind.name}:${item.playlistId ?: 0L}:${item.id.trim()}"

    private fun normalizedName(name: String): String? =
        name.trim().lowercase().takeIf { it.isNotBlank() }

    private fun CatalogKind.toEntryType(): MyListEntryType = when (this) {
        CatalogKind.MOVIES -> MyListEntryType.MOVIE
        CatalogKind.SERIES -> MyListEntryType.SERIES
    }

    private data class ValidatedEntry(
        val oldKey: String,
        val newKey: String,
        val item: CatalogItem,
        val timestamp: Long
    )

    private sealed class CachedMatch {
        data class Movie(val item: AnalyzedItem) : CachedMatch()
        data class Series(val item: AnalyzedSeries) : CachedMatch()
    }

    private class PlaylistContentIndex(
        movies: List<AnalyzedItem>,
        series: List<AnalyzedSeries>
    ) {
        // Películas: candidate.streamId es la única clave real que compara movieMatches (contra
        // item.id o item.streamId indistintamente), así que un único mapa por streamId + otro por
        // nombre normalizado reproducen exactamente la misma prioridad de coincidencia
        // (id/streamId primero, nombre como respaldo) en O(1) en vez de recorrer la lista entera
        // por cada entrada de Mi Lista/Historial a reconciliar.
        private val moviesByStreamId: Map<String, AnalyzedItem> = movies
            .mapNotNull { movie -> movie.streamId?.trim()?.takeIf { it.isNotEmpty() }?.let { it to movie } }
            .toMap()
        private val moviesByName: Map<String, AnalyzedItem> = movies
            .mapNotNull { movie -> normalizedName(movie.name)?.let { it to movie } }
            .toMap()

        // Series: seriesMatches añade una condición extra (buscar el id en los episodios de cada
        // candidata) que no se reduce a una única clave sin indexar también todos los episodios;
        // se deja como recorrido lineal para no arriesgar el emparejamiento de series.
        private val seriesById = series

        /** [allowIdMatch] = false: solo por nombre (el identificador viene de OTRA lista). */
        fun findMatch(item: CatalogItem, allowIdMatch: Boolean = true): CachedMatch? = when (item.kind) {
            CatalogKind.MOVIES -> findMovie(item, allowIdMatch)?.let { CachedMatch.Movie(it) }
            CatalogKind.SERIES -> findSeries(item, allowIdMatch)?.let { CachedMatch.Series(it) }
        }

        private fun findMovie(item: CatalogItem, allowIdMatch: Boolean): AnalyzedItem? {
            if (!allowIdMatch) return normalizedName(item.identityName)?.let { moviesByName[it] }
            if (item.id.isNotBlank()) {
                moviesByStreamId[item.id]?.let { return it }
            }
            val itemStreamId = item.streamId
            if (!itemStreamId.isNullOrBlank()) {
                moviesByStreamId[itemStreamId]?.let { return it }
            }
            return normalizedName(item.identityName)?.let { moviesByName[it] }
        }

        private fun findSeries(item: CatalogItem, allowIdMatch: Boolean): AnalyzedSeries? {
            if (allowIdMatch) return seriesById.firstOrNull { seriesMatches(it, item) }
            val name = normalizedName(item.identityName) ?: return null
            return seriesById.firstOrNull { normalizedName(it.name) == name }
        }

        private fun seriesMatches(candidate: AnalyzedSeries, item: CatalogItem): Boolean {
            val seriesId = candidate.extraAttributes["series_id"]?.trim().orEmpty()
            if (item.id.isNotBlank()) {
                if (seriesId == item.id || seriesId == item.streamId) return true
                if (candidate.episodes.any { it.streamId == item.id }) return true
            }
            if (!item.streamId.isNullOrBlank() && seriesId == item.streamId) return true
            return normalizedName(candidate.name) == normalizedName(item.identityName)
        }

        private fun normalizedName(name: String): String? =
            name.trim().lowercase().takeIf { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "UserSavedContentReconciler"
        /** Reintentos máximos cuando una reproducción aborta la reconciliación a mitad. */
        private const val MAX_PLAYBACK_YIELD_RETRIES = 6
        /** Espera entre reintentos tras ceder el paso a una reproducción. */
        private const val RETRY_AFTER_PLAYBACK_MS = 60_000L
    }
}

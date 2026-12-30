package com.trama.trama.data.repository

import android.content.Context
import androidx.core.content.edit
import com.trama.trama.data.local.dao.WatchHistoryDao
import com.trama.trama.data.local.entities.WatchHistoryEntryEntity
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.catalog.EpisodeWatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class WatchHistoryRepository(
    private val dao: WatchHistoryDao,
    context: Context
) {

    private val changeSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // Mecanismo legado de "Eliminar del historial": ocultaba el título sin borrar su fila. Ya no
    // se escribe (ver [removeFromContinueWatching], que ahora borra la fila igual que al terminar
    // una película), pero se conserva en lectura — y en el backup, ver
    // `WatchHistoryExclusionsBackupHandler` — para no hacer reaparecer exclusiones ya guardadas
    // con el mecanismo anterior.
    private val continueWatchingExclusionPrefs =
        context.applicationContext.getSharedPreferences(
            "continue_watching_exclusions",
            Context.MODE_PRIVATE
        )

    private fun isExcludedFromContinueWatching(itemKey: String): Boolean =
        continueWatchingExclusionPrefs.getBoolean(itemKey, false)

    private fun includeInContinueWatching(itemKey: String) {
        if (continueWatchingExclusionPrefs.contains(itemKey)) {
            continueWatchingExclusionPrefs.edit { remove(itemKey) }
        }
    }

    /** Para el backup: claves actualmente excluidas de "Seguir viendo". */
    fun allContinueWatchingExclusions(): Set<String> =
        continueWatchingExclusionPrefs.all.filterValues { it == true }.keys

    /** Para el restore: sustituye el conjunto de exclusiones por el del backup. */
    fun replaceContinueWatchingExclusions(itemKeys: Collection<String>) {
        continueWatchingExclusionPrefs.edit {
            clear()
            itemKeys.forEach { putBoolean(it, true) }
        }
    }

    @Volatile
    private var progressLookup: ProgressLookup = ProgressLookup.EMPTY

    // Protege las actualizaciones incrementales de progressLookup (patchProgressLookup) entre
    // sí; son operaciones puras en memoria (sin suspensión), por lo que un `synchronized` simple
    // basta y no bloquea el hilo de forma apreciable.
    private val progressLookupLock = Any()

    fun changes(): Flow<Unit> = changeSignal.asSharedFlow()

    /** Registra el título en Seguir viendo en cuanto el usuario pulsa reproducir. */
    suspend fun markStarted(item: CatalogItem) = withContext(Dispatchers.IO) {
        if (!item.kind.isWatchable) return@withContext

        val key = catalogItemKey(item)
        includeInContinueWatching(key)
        val existing = getStoredItemByKey(key)
        val payload = item.normalizedForStorage().copy(
            progress = resolveMarkStartedProgress(item, existing),
            resumePositionMs = resolveMarkStartedPosition(item, existing),
            resumeDurationMs = resolveMarkStartedDuration(item, existing),
            episodeProgressById = baseEpisodeProgressMap(existing)
        )
        dao.upsert(
            WatchHistoryEntryEntity(
                itemKey = key,
                payloadJson = payload.encodeJson().toString(),
                watchedAt = System.currentTimeMillis()
            )
        )
        patchProgressLookup(previous = existing, updated = payload)
        notifyChanged()
    }

    suspend fun recordWatch(
        item: CatalogItem,
        positionMs: Long,
        durationMs: Long,
        notifyListeners: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (!item.kind.isWatchable) return@withContext

        val safePosition = positionMs.coerceAtLeast(0L)
        val safeDuration = durationMs.coerceAtLeast(0L)
        val progress = resolveProgress(safePosition, safeDuration)
        val key = catalogItemKey(item)
        includeInContinueWatching(key)
        val existing = getStoredItemByKey(key)

        if (isCompleted(safePosition, safeDuration, progress)) {
            // Una serie NUNCA pierde su fila al completar un capítulo: la fila guarda el progreso de
            // todos los capítulos. Sin "siguiente" (último capítulo, o serie que llegó sin su lista
            // de episodios) se marca el capítulo como visto y se conserva el resto; la fila deja de
            // salir en "Seguir viendo" (ver isSeriesWithNothingToResume) hasta que se abra otro.
            val continuationPayload = buildSeriesContinuationPayload(item, existing)
                ?: buildSeriesFinishedPayload(item, existing)
            if (continuationPayload != null) {
                dao.upsert(
                    WatchHistoryEntryEntity(
                        itemKey = key,
                        payloadJson = continuationPayload.encodeJson().toString(),
                        watchedAt = System.currentTimeMillis()
                    )
                )
                patchProgressLookup(previous = existing, updated = continuationPayload)
                notifyChanged()
                return@withContext
            }

            clearStoredProgress(key, existing)
            return@withContext
        }

        val payload = item.normalizedForStorage().copy(
            progress = progressForStorage(safePosition, progress),
            resumePositionMs = safePosition,
            resumeDurationMs = safeDuration,
            episodeProgressById = updateEpisodeProgressMap(
                baseMap = baseEpisodeProgressMap(existing),
                item = item,
                positionMs = safePosition,
                durationMs = safeDuration,
                progress = progress
            )
        )
        if (existing != null && shouldSkipWrite(existing, payload)) {
            return@withContext
        }

        dao.upsert(
            WatchHistoryEntryEntity(
                itemKey = key,
                payloadJson = payload.encodeJson().toString(),
                watchedAt = System.currentTimeMillis()
            )
        )
        patchProgressLookup(previous = existing, updated = payload)
        if (notifyListeners) notifyChanged()
    }

    /** Borra la fila de historial por completo y limpia su progreso — lo mismo que ocurre al
     * terminar de ver una película (o el último episodio de una serie sin continuación posible).
     * Compartido entre [recordWatch] (finalización natural) y [removeFromContinueWatching]
     * (finalización pedida por el usuario vía "Eliminar del historial"). */
    private suspend fun clearStoredProgress(key: String, existing: CatalogItem?) {
        val hadEntry = dao.getByKey(key) != null
        dao.deleteByKey(key)
        patchProgressLookup(previous = existing, updated = null)
        if (hadEntry) notifyChanged()
    }

    private fun shouldSkipWrite(existing: CatalogItem, updated: CatalogItem): Boolean {
        if (existing.streamUrl != updated.streamUrl) return false
        if (existing.kind == CatalogKind.SERIES && !isSameResumeEpisode(updated, existing)) return false
        if (existing.episodeProgressById != updated.episodeProgressById) return false
        val positionDelta = kotlin.math.abs(existing.resumePositionMs - updated.resumePositionMs)
        if (positionDelta >= POSITION_WRITE_EPSILON_MS) return false
        return kotlin.math.abs(existing.progress - updated.progress) < PROGRESS_WRITE_EPSILON
    }

    suspend fun getStoredItem(item: CatalogItem): CatalogItem? = withContext(Dispatchers.IO) {
        reloadProgressLookup()
        resolveStoredProgressItem(item, progressLookup)
    }

    /**
     * "Eliminar del historial" (menú Más, solo visible si el título tiene progreso). Hace
     * exactamente lo mismo que terminar de ver una película ([clearStoredProgress]): borra la
     * fila y su progreso por completo, en películas y en series. Volver a reproducir el título
     * después empieza de cero, igual que un título nunca visto.
     */
    suspend fun removeFromContinueWatching(item: CatalogItem) = withContext(Dispatchers.IO) {
        if (!item.kind.isWatchable) return@withContext
        // La clave exacta (catalogItemKey del item mostrado) puede no coincidir con la que se usó
        // para guardar la fila real (p. ej. el reproductor guardó con un id/streamId ligeramente
        // distinto) — por eso getStoredItem() usa resolveStoredProgressItem() en vez de un lookup
        // directo. Hay que resolver primero la fila REAL y borrar con SU clave.
        reloadProgressLookup()
        val stored = resolveStoredProgressItem(item, progressLookup) ?: return@withContext
        clearStoredProgress(catalogItemKey(stored), stored)
    }

    suspend fun getHomeContinueWatching(limit: Int): List<CatalogItem> = withContext(Dispatchers.IO) {
        dao.getAll()
            .asSequence()
            .filterNot { isExcludedFromContinueWatching(it.itemKey) }
            .mapNotNull { decodeCatalogItem(it.payloadJson) }
            .filterNot { isSeriesWithNothingToResume(it) }
            .take(limit)
            .toList()
    }

    /**
     * Igual que [getHomeContinueWatching] pero sin límite — usado por la pantalla "ver todos".
     *
     * @param kind si no es null, solo elementos de ese tipo (pantalla "Más" abierta desde Películas o
     *   Series). Desde Inicio se pasa null y se mezclan películas y series, como en su fila.
     */
    suspend fun getContinueWatchingAll(kind: CatalogKind? = null): List<CatalogItem> = withContext(Dispatchers.IO) {
        dao.getAll()
            .filterNot { isExcludedFromContinueWatching(it.itemKey) }
            .mapNotNull { decodeCatalogItem(it.payloadJson) }
            .filterNot { isSeriesWithNothingToResume(it) }
            .filter { kind == null || it.kind == kind }
    }

    suspend fun getAll(): List<CatalogItem> = withContext(Dispatchers.IO) {
        dao.getAll().mapNotNull { decodeCatalogItem(it.payloadJson) }
    }

    suspend fun warmProgressLookup() = withContext(Dispatchers.IO) {
        reloadProgressLookup()
    }

    suspend fun mergePlaybackProgress(items: List<CatalogItem>): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyList()
        reloadProgressLookup()

        items.map { item -> applyStoredProgress(item) }
    }

    fun playbackProgressFor(item: CatalogItem): Float {
        val stored = resolveStoredProgressItem(item, progressLookup) ?: return 0f
        return displayProgress(stored)
    }

    fun episodePlaybackProgress(series: CatalogItem, episode: CatalogEpisode): Float {
        val stored = resolveStoredProgressItem(series, progressLookup) ?: return 0f
        return resolveEpisodePlaybackProgress(stored, episode)
    }

    /**
     * Por dónde se quedó UN episodio concreto de [series], aunque no sea el último visto; `null`
     * si no se empezó o ya se terminó. El progreso de cada episodio se conserva en
     * `episodeProgressById` al pasar a otro, pero quien lanzaba un episodio solo miraba el "último
     * visto" de la serie: volver a uno anterior lo abría desde cero y el primer guardado pisaba
     * su progreso. Es una consulta en memoria (como [episodePlaybackProgress]).
     */
    fun episodeResumeState(series: CatalogItem, episode: CatalogEpisode): EpisodeWatchProgress? {
        val stored = resolveStoredProgressItem(series, progressLookup) ?: return null
        val state = lookupEpisodeProgress(stored.episodeProgressById, episode) ?: return null
        if (state.completed || state.positionMs < MIN_RESUME_POSITION_MS) return null
        return state
    }

    private fun applyStoredProgress(item: CatalogItem): CatalogItem {
        val stored = resolveStoredProgressItem(item, progressLookup) ?: return item
        return item.copy(
            progress = displayProgress(stored),
            streamUrl = item.streamUrl ?: stored.streamUrl,
            resumeSeason = stored.resumeSeason,
            resumeEpisode = stored.resumeEpisode,
            resumeEpisodeId = stored.resumeEpisodeId,
            resumeEpisodeTitle = stored.resumeEpisodeTitle,
            resumePositionMs = stored.resumePositionMs,
            resumeDurationMs = stored.resumeDurationMs
        )
    }

    private suspend fun reloadProgressLookup() {
        val storedItems = dao.getAll().mapNotNull { decodeCatalogItem(it.payloadJson) }
        progressLookup = buildProgressLookup(storedItems)
    }

    /**
     * Actualiza [progressLookup] solo con el ítem que acaba de escribirse/borrarse, en vez de
     * recargar y redecodificar toda la tabla ([reloadProgressLookup]) — evita el coste O(historial)
     * que se repetía cada 30s durante la reproducción VOD. Reproduce exactamente las mismas
     * fórmulas de clave que [buildProgressLookup] para no cambiar el comportamiento de búsqueda,
     * solo aplicarlo de forma incremental. Los puntos de lectura/reconciliación
     * ([getStoredItem], [mergePlaybackProgress], [warmProgressLookup], [onReconciled])
     * siguen usando la recarga completa como red de seguridad.
     */
    private fun patchProgressLookup(previous: CatalogItem?, updated: CatalogItem?) {
        synchronized(progressLookupLock) {
            val current = progressLookup
            val byExactKey = current.byExactKey.toMutableMap()
            val byKindAndId = current.byKindAndId.toMutableMap()
            val byKindAndStreamId = current.byKindAndStreamId.toMutableMap()
            val byKindAndName = current.byKindAndName.toMutableMap()
            val byKindAndStreamUrl = current.byKindAndStreamUrl.toMutableMap()
            val allItems = current.allItems.toMutableList()

            if (previous != null) {
                val previousKey = catalogItemKey(previous)
                allItems.removeAll { catalogItemKey(it) == previousKey }
                byExactKey.remove(previousKey)
                byKindAndId.remove("${previous.kind.name}:${previous.id}")
                previous.streamId?.takeIf { it.isNotBlank() }?.let {
                    byKindAndStreamId.remove("${previous.kind.name}:$it")
                }
                normalizedLookupName(previous.identityName)?.let { nameKey ->
                    byKindAndName.remove("${previous.kind.name}:$nameKey")
                }
                previous.streamUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
                    byKindAndStreamUrl.remove("${previous.kind.name}:$url")
                    byKindAndStreamUrl.remove("${previous.kind.name}:${normalizeStreamUrl(url)}")
                }
            }

            if (updated != null) {
                val updatedKey = catalogItemKey(updated)
                allItems.add(updated)
                byExactKey[updatedKey] = updated
                byKindAndId["${updated.kind.name}:${updated.id}"] = updated
                updated.streamId?.takeIf { it.isNotBlank() }?.let {
                    byKindAndStreamId["${updated.kind.name}:$it"] = updated
                }
                normalizedLookupName(updated.identityName)?.let { nameKey ->
                    byKindAndName["${updated.kind.name}:$nameKey"] = updated
                }
                updated.streamUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
                    byKindAndStreamUrl["${updated.kind.name}:$url"] =
                        urlKeyItem(updated, url, byKindAndStreamUrl)
                    byKindAndStreamUrl["${updated.kind.name}:${normalizeStreamUrl(url)}"] =
                        urlKeyItem(updated, normalizeStreamUrl(url), byKindAndStreamUrl)
                }
            }

            progressLookup = ProgressLookup(
                byExactKey = byExactKey,
                byKindAndId = byKindAndId,
                byKindAndStreamId = byKindAndStreamId,
                byKindAndName = byKindAndName,
                byKindAndStreamUrl = byKindAndStreamUrl,
                allItems = allItems
            )
        }
    }

    private suspend fun getStoredItemByKey(key: String): CatalogItem? =
        dao.getByKey(key)?.let { decodeCatalogItem(it.payloadJson) }

    private fun resolveMarkStartedProgress(item: CatalogItem, existing: CatalogItem?): Float {
        if (item.progress > 0f) return item.progress
        if (existing == null) return 0f
        if (item.kind == CatalogKind.SERIES && !isSameResumeEpisode(item, existing)) return 0f
        return existing.progress
    }

    private fun resolveMarkStartedPosition(item: CatalogItem, existing: CatalogItem?): Long {
        if (item.resumePositionMs >= MIN_RESUME_POSITION_MS) return item.resumePositionMs
        if (existing == null) return 0L
        if (item.kind == CatalogKind.SERIES && !isSameResumeEpisode(item, existing)) return 0L
        return existing.resumePositionMs
    }

    private fun resolveMarkStartedDuration(item: CatalogItem, existing: CatalogItem?): Long {
        if (item.resumeDurationMs > 0L) return item.resumeDurationMs
        if (existing == null) return 0L
        if (item.kind == CatalogKind.SERIES && !isSameResumeEpisode(item, existing)) return 0L
        return existing.resumeDurationMs
    }

    private fun isSameResumeEpisode(item: CatalogItem, existing: CatalogItem): Boolean {
        val itemEpisodeId = item.resumeEpisodeId
        val existingEpisodeId = existing.resumeEpisodeId
        if (!itemEpisodeId.isNullOrBlank() && !existingEpisodeId.isNullOrBlank()) {
            return itemEpisodeId == existingEpisodeId
        }
        return item.resumeSeason == existing.resumeSeason && item.resumeEpisode == existing.resumeEpisode
    }

    private fun isCompleted(positionMs: Long, durationMs: Long, progress: Float): Boolean {
        if (durationMs > 0L && positionMs > 0L) {
            return positionMs.toFloat() / durationMs >= COMPLETED_PROGRESS_THRESHOLD
        }
        return progress >= COMPLETED_PROGRESS_THRESHOLD
    }

    private fun progressForStorage(positionMs: Long, progress: Float): Float {
        if (progress > 0f) return progress.coerceAtLeast(MIN_VISIBLE_PROGRESS)
        if (positionMs >= MIN_RESUME_POSITION_MS) return MIN_VISIBLE_PROGRESS
        return 0f
    }

    private fun resolveProgress(positionMs: Long, durationMs: Long): Float {
        if (durationMs > 0L) {
            return (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        }
        return 0f
    }

    private fun buildSeriesContinuationPayload(item: CatalogItem, existing: CatalogItem?): CatalogItem? {
        if (item.kind != CatalogKind.SERIES || item.episodes.isEmpty()) return null
        val nextEpisode = nextEpisode(item) ?: return null
        return item.normalizedForStorage().copy(
            progress = 0f,
            streamUrl = nextEpisode.streamUrl ?: item.streamUrl,
            resumeSeason = nextEpisode.season,
            resumeEpisode = nextEpisode.episode,
            resumeEpisodeId = nextEpisode.id,
            resumeEpisodeTitle = nextEpisode.title,
            resumePositionMs = 0L,
            resumeDurationMs = 0L,
            episodeProgressById = markEpisodeCompleted(
                baseMap = baseEpisodeProgressMap(existing ?: item),
                item = item
            )
        )
    }

    /**
     * Capítulo completado sin siguiente conocido: la fila sigue apuntando a ese capítulo, sin
     * posición que reanudar y con él marcado como visto. `null` para películas (su fila sí se
     * borra) o si no se puede identificar el capítulo.
     */
    private fun buildSeriesFinishedPayload(item: CatalogItem, existing: CatalogItem?): CatalogItem? {
        if (item.kind != CatalogKind.SERIES) return null
        episodeStorageKey(item.resumeEpisodeId, item.resumeSeason, item.resumeEpisode) ?: return null
        return item.normalizedForStorage().copy(
            progress = 0f,
            resumePositionMs = 0L,
            resumeDurationMs = 0L,
            episodeProgressById = markEpisodeCompleted(
                baseMap = baseEpisodeProgressMap(existing),
                item = item
            )
        )
    }

    /** Serie cuyo capítulo "a reanudar" ya está visto entero: no hay nada que seguir viendo. */
    private fun isSeriesWithNothingToResume(stored: CatalogItem): Boolean {
        if (stored.kind != CatalogKind.SERIES) return false
        val key = episodeStorageKey(stored.resumeEpisodeId, stored.resumeSeason, stored.resumeEpisode)
            ?: return false
        return stored.episodeProgressById[key]?.completed == true
    }

    private fun updateEpisodeProgressMap(
        baseMap: Map<String, EpisodeWatchProgress>,
        item: CatalogItem,
        positionMs: Long,
        durationMs: Long,
        progress: Float
    ): Map<String, EpisodeWatchProgress> {
        if (item.kind != CatalogKind.SERIES) return baseMap
        val episodeId = episodeStorageKey(item.resumeEpisodeId, item.resumeSeason, item.resumeEpisode)
            ?: return baseMap
        val updated = baseMap.toMutableMap()
        updated[episodeId] = EpisodeWatchProgress(
            progress = progressForStorage(positionMs, progress),
            positionMs = positionMs,
            durationMs = durationMs,
            completed = false
        )
        return updated
    }

    private fun markEpisodeCompleted(
        baseMap: Map<String, EpisodeWatchProgress>,
        item: CatalogItem
    ): Map<String, EpisodeWatchProgress> {
        val episodeId = episodeStorageKey(item.resumeEpisodeId, item.resumeSeason, item.resumeEpisode)
            ?: return baseMap
        val updated = baseMap.toMutableMap()
        updated[episodeId] = EpisodeWatchProgress(
            progress = 1f,
            positionMs = item.resumePositionMs,
            durationMs = item.resumeDurationMs,
            completed = true
        )
        return updated
    }

    private fun baseEpisodeProgressMap(existing: CatalogItem?): Map<String, EpisodeWatchProgress> {
        if (existing == null) return emptyMap()
        return mergeEpisodeProgressMaps(
            existing.episodeProgressById,
            snapshotCurrentEpisodeProgress(existing)
        )
    }

    private fun snapshotCurrentEpisodeProgress(stored: CatalogItem): Map<String, EpisodeWatchProgress> {
        if (stored.kind != CatalogKind.SERIES) return emptyMap()
        val episodeId = episodeStorageKey(stored.resumeEpisodeId, stored.resumeSeason, stored.resumeEpisode)
            ?: return emptyMap()
        if (
            stored.progress < MIN_VISIBLE_PROGRESS &&
            stored.resumePositionMs < MIN_RESUME_POSITION_MS
        ) {
            return emptyMap()
        }
        val progress = resolveProgress(stored.resumePositionMs, stored.resumeDurationMs)
            .takeIf { it > 0f } ?: stored.progress
        return mapOf(
            episodeId to EpisodeWatchProgress(
                progress = progressForStorage(stored.resumePositionMs, progress),
                positionMs = stored.resumePositionMs,
                durationMs = stored.resumeDurationMs,
                completed = isCompleted(stored.resumePositionMs, stored.resumeDurationMs, progress)
            )
        )
    }

    private fun mergeEpisodeProgressMaps(
        vararg maps: Map<String, EpisodeWatchProgress>
    ): Map<String, EpisodeWatchProgress> {
        val result = linkedMapOf<String, EpisodeWatchProgress>()
        maps.forEach { map ->
            map.forEach { (key, state) ->
                val existing = result[key]
                result[key] = when {
                    existing == null -> state
                    state.completed -> state
                    existing.completed -> existing
                    state.positionMs >= existing.positionMs -> state
                    else -> existing
                }
            }
        }
        return result
    }

    private fun episodeStorageKey(
        episodeId: String?,
        season: Int?,
        episode: Int?
    ): String? = episodeId?.takeIf { it.isNotBlank() } ?: seasonEpisodeKey(season, episode)

    private fun seasonEpisodeKey(season: Int?, episode: Int?): String? {
        if (season == null || episode == null) return null
        return "s${season}e$episode"
    }

    private fun nextEpisode(item: CatalogItem): CatalogEpisode? {
        val currentEpisodeId = item.resumeEpisodeId
        val orderedEpisodes = item.episodes.sortedWith(
            compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE })
        )
        if (!currentEpisodeId.isNullOrBlank()) {
            val currentIndex = orderedEpisodes.indexOfFirst { it.id == currentEpisodeId }
            if (currentIndex >= 0 && currentIndex + 1 < orderedEpisodes.size) {
                return orderedEpisodes[currentIndex + 1]
            }
        }

        val currentSeason = item.resumeSeason
        val currentEpisode = item.resumeEpisode
        if (currentSeason != null && currentEpisode != null) {
            val currentIndex = orderedEpisodes.indexOfFirst {
                it.season == currentSeason && it.episode == currentEpisode
            }
            if (currentIndex >= 0 && currentIndex + 1 < orderedEpisodes.size) {
                return orderedEpisodes[currentIndex + 1]
            }
        }
        return null
    }

    private fun CatalogItem.normalizedForStorage(): CatalogItem =
        copy(
            streamUrl = streamUrl?.trim()?.takeIf { it.isNotBlank() },
            episodes = emptyList()
        )

    private fun decodeCatalogItem(payload: String): CatalogItem? =
        runCatching { CatalogItem.decodeJson(JSONObject(payload)) }
            .getOrNull()
            ?.takeIf { it.kind.isWatchable }
            ?.let(::dropForeignStreamUrl)

    /** Autocuración sin tocar la BD: una película guardada con la URL de OTRA (efecto del
     *  emparejamiento antiguo por texto) se lee sin URL, y se reconstruye al abrir su ficha. */
    private fun dropForeignStreamUrl(item: CatalogItem): CatalogItem =
        if (item.kind == CatalogKind.MOVIES &&
            StreamUrlIdentity.contradictsId(item.streamUrl, item.streamId?.takeIf { it.isNotBlank() } ?: item.id)
        ) {
            item.copy(streamUrl = null)
        } else {
            item
        }

    private fun catalogItemKey(item: CatalogItem): String =
        "${item.kind.name}:${item.playlistId ?: 0L}:${item.id}"

    private data class ProgressLookup(
        val byExactKey: Map<String, CatalogItem>,
        val byKindAndId: Map<String, CatalogItem>,
        val byKindAndStreamId: Map<String, CatalogItem>,
        val byKindAndName: Map<String, CatalogItem>,
        val byKindAndStreamUrl: Map<String, CatalogItem>,
        val allItems: List<CatalogItem>
    ) {
        companion object {
            val EMPTY = ProgressLookup(
                byExactKey = emptyMap(),
                byKindAndId = emptyMap(),
                byKindAndStreamId = emptyMap(),
                byKindAndName = emptyMap(),
                byKindAndStreamUrl = emptyMap(),
                allItems = emptyList()
            )
        }
    }

    private fun buildProgressLookup(storedItems: List<CatalogItem>): ProgressLookup {
        val byExactKey = mutableMapOf<String, CatalogItem>()
        val byKindAndId = mutableMapOf<String, CatalogItem>()
        val byKindAndStreamId = mutableMapOf<String, CatalogItem>()
        val byKindAndName = mutableMapOf<String, CatalogItem>()
        val byKindAndStreamUrl = mutableMapOf<String, CatalogItem>()

        storedItems.forEach { stored ->
            byExactKey[catalogItemKey(stored)] = stored
            byKindAndId["${stored.kind.name}:${stored.id}"] = stored
            stored.streamId?.takeIf { it.isNotBlank() }?.let {
                byKindAndStreamId["${stored.kind.name}:$it"] = stored
            }
            normalizedLookupName(stored.identityName)?.let { nameKey ->
                byKindAndName["${stored.kind.name}:$nameKey"] = stored
            }
            stored.streamUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
                byKindAndStreamUrl["${stored.kind.name}:$url"] = urlKeyItem(stored, url, byKindAndStreamUrl)
                byKindAndStreamUrl["${stored.kind.name}:${normalizeStreamUrl(url)}"] =
                    urlKeyItem(stored, normalizeStreamUrl(url), byKindAndStreamUrl)
            }
        }

        return ProgressLookup(
            byExactKey = byExactKey,
            byKindAndId = byKindAndId,
            byKindAndStreamId = byKindAndStreamId,
            byKindAndName = byKindAndName,
            byKindAndStreamUrl = byKindAndStreamUrl,
            allItems = storedItems
        )
    }

    private fun urlKeyItem(
        stored: CatalogItem,
        url: String,
        target: MutableMap<String, CatalogItem>
    ): CatalogItem {
        val key = "${stored.kind.name}:$url"
        val existing = target[key]
        return when {
            existing == null -> stored
            itemPlaylistId(existing) == itemPlaylistId(stored) -> stored
            else -> existing
        }.also { target[key] = it }
    }

    private fun resolveStoredProgressItem(item: CatalogItem, lookup: ProgressLookup): CatalogItem? {
        lookup.byExactKey[catalogItemKey(item)]?.let { return it }
        lookup.byKindAndId["${item.kind.name}:${item.id}"]?.let { return it }
        item.streamId?.let { lookup.byKindAndStreamId["${item.kind.name}:$it"] }?.let { return it }
        item.streamId?.let { lookup.byKindAndId["${item.kind.name}:$it"] }?.let { return it }
        lookup.byKindAndStreamId["${item.kind.name}:${item.id}"]?.let { return it }
        normalizedLookupName(item.identityName)?.let { nameKey ->
            lookup.byKindAndName["${item.kind.name}:$nameKey"]?.let { stored ->
                if (playlistsCompatible(item, stored)) return stored
            }
        }
        item.streamUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
            lookup.byKindAndStreamUrl["${item.kind.name}:${normalizeStreamUrl(url)}"]?.let { stored ->
                if (playlistsCompatible(item, stored)) return stored
            }
            lookup.byKindAndStreamUrl["${item.kind.name}:$url"]?.let { stored ->
                if (playlistsCompatible(item, stored)) return stored
            }
        }
        return lookup.allItems.firstOrNull { catalogItemsMatch(it, item) }
    }

    private fun catalogItemsMatch(stored: CatalogItem, item: CatalogItem): Boolean {
        if (stored.kind != item.kind) return false
        if (!playlistsCompatible(item, stored)) return false

        if (stored.id == item.id) return true
        if (!stored.streamId.isNullOrBlank()) {
            if (stored.streamId == item.id || stored.streamId == item.streamId) return true
        }
        if (!item.streamId.isNullOrBlank() && stored.id == item.streamId) return true

        val storedUrl = stored.streamUrl?.trim()?.takeIf { it.isNotBlank() }
        val itemUrl = item.streamUrl?.trim()?.takeIf { it.isNotBlank() }
        if (storedUrl != null && itemUrl != null && streamUrlsMatch(storedUrl, itemUrl)) return true
        if (storedUrl != null && streamUrlReferencesId(storedUrl, item)) return true
        if (itemUrl != null && streamUrlReferencesId(itemUrl, stored)) return true

        val storedName = normalizedLookupName(stored.identityName)
        val itemName = normalizedLookupName(item.identityName)
        return storedName != null && storedName == itemName
    }

    private fun streamUrlReferencesId(url: String, item: CatalogItem): Boolean =
        StreamUrlIdentity.referencesId(url, item.id) || StreamUrlIdentity.referencesId(url, item.streamId)

    private fun streamUrlsMatch(first: String, second: String): Boolean {
        if (first == second) return true
        return normalizeStreamUrl(first) == normalizeStreamUrl(second)
    }

    private fun normalizeStreamUrl(url: String): String =
        url.trim().substringBefore('?').trimEnd('/')

    private fun normalizedLookupName(name: String): String? =
        name.trim().lowercase().takeIf { it.isNotBlank() }

    private fun itemPlaylistId(item: CatalogItem): Long? = item.playlistId?.takeIf { it > 0L }

    private fun playlistsCompatible(item: CatalogItem, stored: CatalogItem): Boolean {
        val itemPlaylist = itemPlaylistId(item)
        val storedPlaylist = itemPlaylistId(stored)
        return itemPlaylist == null || storedPlaylist == null || itemPlaylist == storedPlaylist
    }

    private fun notifyChanged() {
        changeSignal.tryEmit(Unit)
    }

    suspend fun onReconciled() = withContext(Dispatchers.IO) {
        reloadProgressLookup()
        notifyChanged()
    }

    private val CatalogKind.isWatchable: Boolean
        get() = this == CatalogKind.MOVIES || this == CatalogKind.SERIES

    companion object {
        const val MIN_VISIBLE_PROGRESS = 0.02f
        const val RESUME_PLAYBACK_MIN_PROGRESS = 0.03f
        const val MIN_RESUME_POSITION_MS = 3_000L
        private const val PROGRESS_WRITE_EPSILON = 0.008f
        private const val POSITION_WRITE_EPSILON_MS = 2_000L
        const val COMPLETED_PROGRESS_THRESHOLD = 0.95f

        fun displayProgress(item: CatalogItem): Float {
            val ratioProgress = if (item.resumeDurationMs > 0L && item.resumePositionMs > 0L) {
                (item.resumePositionMs.toFloat() / item.resumeDurationMs).coerceIn(0f, 1f)
            } else {
                null
            }
            return when {
                ratioProgress != null && ratioProgress >= MIN_VISIBLE_PROGRESS -> ratioProgress
                item.progress >= MIN_VISIBLE_PROGRESS -> item.progress
                ratioProgress != null -> ratioProgress.coerceAtLeast(MIN_VISIBLE_PROGRESS)
                item.resumePositionMs >= MIN_RESUME_POSITION_MS -> MIN_VISIBLE_PROGRESS
                else -> 0f
            }
        }

        fun displayEpisodeProgress(state: EpisodeWatchProgress): Float {
            if (state.completed) return 1f
            val ratioProgress = if (state.durationMs > 0L && state.positionMs > 0L) {
                (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else {
                null
            }
            return when {
                ratioProgress != null && ratioProgress >= MIN_VISIBLE_PROGRESS -> ratioProgress
                state.progress >= MIN_VISIBLE_PROGRESS -> state.progress
                ratioProgress != null -> ratioProgress.coerceAtLeast(MIN_VISIBLE_PROGRESS)
                state.positionMs >= MIN_RESUME_POSITION_MS -> MIN_VISIBLE_PROGRESS
                else -> 0f
            }
        }

        fun resolveEpisodePlaybackProgress(stored: CatalogItem, episode: CatalogEpisode): Float {
            lookupEpisodeProgress(stored.episodeProgressById, episode)?.let {
                return displayEpisodeProgress(it)
            }
            if (isResumeEpisode(episode, stored)) {
                return displayProgress(stored)
            }
            return 0f
        }

        private fun lookupEpisodeProgress(
            map: Map<String, EpisodeWatchProgress>,
            episode: CatalogEpisode
        ): EpisodeWatchProgress? {
            map[episode.id]?.let { return it }
            val season = episode.season
            val episodeNum = episode.episode
            if (season != null && episodeNum != null) {
                map["s${season}e$episodeNum"]?.let { return it }
            }
            return null
        }

        private fun isResumeEpisode(episode: CatalogEpisode, stored: CatalogItem): Boolean {
            if (!stored.resumeEpisodeId.isNullOrBlank()) {
                return stored.resumeEpisodeId == episode.id
            }
            return stored.resumeSeason == episode.season && stored.resumeEpisode == episode.episode
        }
    }
}

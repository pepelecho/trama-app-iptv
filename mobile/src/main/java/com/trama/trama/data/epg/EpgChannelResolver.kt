package com.trama.trama.data.epg

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.entities.EpgChannelResolutionEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.mapper.toAnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.repository.EpgSourceRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Motor de resolución canal-IPTV -> canal-EPG: matching (delante de [EpgRoomEngine]), persistencia
 * ([EpgChannelResolutionStore]) y el control de revisión por playlist que decide cuándo una
 * resolución guardada sigue siendo válida. Extraído de `TvEpgService` (que sigue siendo el punto
 * de entrada público sin cambios de API) únicamente para que esta lógica -- la que de verdad
 * cambia con la auditoría EPG ("matching proactivo durante la actualización, no al abrir la
 * guía") -- se pueda probar en JVM puro: a diferencia de `TvEpgService`, no depende de
 * `EpgDiskCacheStore` (necesita `Context` de Android) ni de `EpgLoader`.
 */
class EpgChannelResolver(
    private val epgSourceRepository: EpgSourceRepository,
    private val epgRoomEngine: EpgRoomEngine,
    private val resolutionStore: EpgChannelResolutionStore,
    /** Único acceso a canales IPTV que necesita este motor: enumerar (paginado) todos los
     *  canales de una playlist para el matching proactivo tras actualizar su EPG (ver
     *  [resolveAllChannelsProactively]). Deliberadamente el DAO, no PlaylistRepository -- evita
     *  añadir una dependencia EPG a un repositorio genérico de catálogo. */
    private val channelDao: ChannelDao
) {

    /** Tick global: "algo cambió, quizá convenga revisar lo que tengo pintado" -- sin significado
     *  de scope propio, solo un contador monótono que emite un valor distinto en cada cambio real
     *  (usado por HomeFragment/TvViewModel/SearchRepository para saber si hay algo nuevo que
     *  mirar). La decisión de si una resolución concreta sigue siendo válida NO se basa en esto,
     *  sino en [playlistRevisions] -- ver el porqué en el KDoc de [revisionFor]. */
    private val _indexRevisions = MutableStateFlow(0L)
    val indexRevisions: StateFlow<Long> = _indexRevisions.asStateFlow()

    /** Sello monótono compartido para publicar revisiones -- cada bump (de cualquier playlist)
     *  consume un valor nuevo y único, así que dos playlists nunca comparten sello aunque se
     *  actualicen "a la vez". */
    private val revisionCounter = AtomicLong(0L)

    /**
     * Revisión vigente POR PLAYLIST -- antes [indexRevisions] era el único sello y era global:
     * actualizar la fuente EPG de la playlist A marcaba como `Stale` (ver
     * [EpgChannelResolutionStore.Lookup]) las resoluciones ya buenas de la playlist B, aunque su
     * EPG no hubiera cambiado en absoluto. Cada fuente EPG pertenece a una única playlist
     * ([EpgSourceEntity.playlistId]), así que el matching de una playlist nunca puede verse
     * afectado por la actualización de otra -- el scope correcto de invalidación es la playlist,
     * no la app entera. Empieza en 0 para playlists nunca actualizadas (mismo valor por defecto
     * que ya usaba [indexRevisions] antes de este cambio).
     */
    private val playlistRevisions = ConcurrentHashMap<Long, Long>()

    /**
     * [playlistRevisions] y [revisionCounter] son estado en memoria -- viven lo que vive el
     * proceso. Al cerrar la app por completo y reabrirla, ambos volverían a arrancar en su valor
     * por defecto (mapa vacío / contador a 0), mientras que Room sigue teniendo filas de
     * `epg_channel_resolutions` con el `indexRevision` de antes de cerrar (p. ej. 7). Sin este
     * arranque, la primera comparación tras reabrir sería "0 (en memoria) != 7 (persistido)" --
     * TODAS las filas quedarían `Stale` y se repetiría el matching completo en el primer
     * `resolveChannelRefs`/`finalizeUpdate`, exactamente lo que esta arquitectura debía evitar.
     * Se ejecuta una sola vez por proceso (guardado por [bootstrapped]), perezoso -- no antes de
     * la primera resolución/actualización real, para no añadir trabajo al arranque de la app si
     * la EPG no llega a usarse en la sesión.
     */
    private val bootstrapMutex = Mutex()
    @Volatile
    private var bootstrapped = false

    private suspend fun ensureRevisionsRestored() {
        if (bootstrapped) return
        bootstrapMutex.withLock {
            if (bootstrapped) return@withLock
            var globalMax = 0L
            resolutionStore.maxRevisionByPlaylist().forEach { row ->
                playlistRevisions.putIfAbsent(row.playlistId, row.maxRevision)
                if (row.maxRevision > globalMax) globalMax = row.maxRevision
            }
            // El contador debe seguir generando sellos nunca usados: si arrancara en 0 igual que
            // en un proceso nuevo, la próxima actualización real podría mintar una revisión que
            // por pura coincidencia numérica ya existía en Room de antes de cerrar la app -- esa
            // actualización pasaría todos sus canales por "Hit" sin comprobar nada, ignorando en
            // silencio un reindexado real.
            if (globalMax > revisionCounter.get()) {
                revisionCounter.set(globalMax)
            }
            bootstrapped = true
        }
    }

    fun revisionFor(playlistId: Long): Long = playlistRevisions[playlistId] ?: 0L

    /** Config de fuentes EPG cambiada (habilitar/deshabilitar/reordenar/añadir/quitar): puede
     *  cambiar qué fuente gana el matching aunque no se haya reindexado ningún XMLTV, así que
     *  las resoluciones persistidas de ESA playlist deben quedar stale igual que con un
     *  reindexado real -- pero solo las de esa playlist, ver [revisionFor]. */
    suspend fun bumpIndexRevision(playlistId: Long) {
        ensureRevisionsRestored()
        playlistRevisions[playlistId] = revisionCounter.incrementAndGet()
        _indexRevisions.update { it + 1L }
    }

    /**
     * Resolución canal Trama -> canal EPG con persistencia (Room), delante del matching real
     * de [EpgRoomEngine.resolveChannels]. Ver [EpgChannelResolutionStore]. El algoritmo de
     * matching en sí (aliases, prioridad de fuentes, primera coincidencia) no cambia -- esto
     * solo evita repetirlo cuando ya se hizo para la misma revisión y los mismos datos de
     * entrada. Camino "bajo demanda": usa la revisión YA publicada de la playlist (ver
     * [revisionFor]) -- a diferencia de [resolveAllChannelsProactively], que resuelve por
     * adelantado contra una revisión todavía sin publicar.
     */
    suspend fun resolveChannelRefs(
        playlistId: Long,
        items: List<AnalyzedItem>
    ): List<EpgRoomEngine.ResolvedChannel?> {
        ensureRevisionsRestored()
        return resolveChannelRefsInternal(playlistId, items, revisionFor(playlistId)).results
    }

    /** Resultado de resolver un lote contra una revisión concreta -- separado de la lista de
     *  resultados para que tanto el camino bajo demanda (guía/reproductor/slider) como el
     *  matching proactivo del pipeline de actualización puedan reportar sus propias métricas
     *  (instrumentación EPG_TIMING/GUIDE_TIMING) sin duplicar la lógica de resolución en sí. */
    internal data class ResolveBatchOutcome(
        val results: List<EpgRoomEngine.ResolvedChannel?>,
        val dbHits: Int,
        val negativeHits: Int,
        val newlyMatched: Int,
        val newlyUnresolved: Int,
        val resolutionLookupMs: Long,
        val matchingMs: Long,
        val persistenceMs: Long
    )

    internal suspend fun resolveChannelRefsInternal(
        playlistId: Long,
        items: List<AnalyzedItem>,
        revision: Long
    ): ResolveBatchOutcome {
        if (items.isEmpty()) {
            return ResolveBatchOutcome(emptyList(), 0, 0, 0, 0, 0, 0, 0)
        }
        val overallStart = EpgMetrics.now()
        val channelKeys = items.map { ChannelKeyResolver.compositeKey(playlistId, it) }
        val matchInputByKey = channelKeys.indices.associate { channelKeys[it] to matchInputKey(items[it]) }

        val readStart = EpgMetrics.now()
        val lookups = resolutionStore.getBatch(channelKeys, matchInputByKey, revision)
        val readTimeMs = EpgMetrics.elapsedMs(readStart)

        val results = arrayOfNulls<EpgRoomEngine.ResolvedChannel>(items.size)
        val missingIndices = mutableListOf<Int>()
        var dbHits = 0
        var negativeHits = 0
        var misses = 0
        var staleCount = 0

        channelKeys.forEachIndexed { index, key ->
            when (val lookup = lookups[key]) {
                is EpgChannelResolutionStore.Lookup.Hit -> {
                    results[index] = lookup.resolved
                    dbHits++
                }
                EpgChannelResolutionStore.Lookup.NegativeHit -> negativeHits++
                EpgChannelResolutionStore.Lookup.Stale -> {
                    missingIndices += index
                    staleCount++
                }
                EpgChannelResolutionStore.Lookup.Miss, null -> {
                    missingIndices += index
                    misses++
                }
            }
        }

        var matchTimeMs = 0L
        var writeTimeMs = 0L
        var newlyMatched = 0
        var newlyUnresolved = 0
        if (missingIndices.isNotEmpty()) {
            val sources = enabledSources(playlistId)
            val missingItems = missingIndices.map { items[it] }
            EpgMetrics.log(
                "epgResolution.matchingStarted", null,
                "playlist" to playlistId, "channels" to missingItems.size
            )
            val matchStart = EpgMetrics.now()
            val freshlyResolved = epgRoomEngine.resolveChannels(sources, missingItems)
            matchTimeMs = EpgMetrics.elapsedMs(matchStart)
            EpgMetrics.log("epgResolution.matchingFinished", matchTimeMs, "channels" to missingItems.size)

            val toSave = ArrayList<EpgChannelResolutionEntity>(missingIndices.size)
            missingIndices.forEachIndexed { i, originalIndex ->
                val resolved = freshlyResolved.getOrNull(i)
                results[originalIndex] = resolved
                if (resolved != null) newlyMatched++ else newlyUnresolved++
                val key = channelKeys[originalIndex]
                toSave += EpgChannelResolutionEntity(
                    channelKey = key,
                    playlistId = playlistId,
                    epgSourceId = resolved?.sourceId,
                    epgChannelId = resolved?.channelId,
                    matchInputKey = matchInputByKey.getValue(key),
                    indexRevision = revision,
                    resolvedAt = System.currentTimeMillis()
                )
            }
            val writeStart = EpgMetrics.now()
            resolutionStore.saveBatch(toSave)
            writeTimeMs = EpgMetrics.elapsedMs(writeStart)
            EpgMetrics.log("epgResolution.resolutionBatchSaved", writeTimeMs, "channels" to toSave.size)
        }

        // Los aciertos de Room no traen iconUrl (el store no lo conoce) -- se completa aquí con
        // una consulta directa por sourceId (sin matching), agrupada para no ir canal a canal.
        // HashSet: `missingIndices` es una lista, y `in` sobre ella dentro de este filtro era
        // O(canales x pendientes) -- con decenas de miles de canales y muchos por resolver (primer
        // uso tras reindexar, lista recién importada) eso solo ya eran segundos de CPU. Mismo
        // resultado, coste lineal.
        val missingSet = missingIndices.toHashSet()
        val hitsBySource = results.indices
            .filter { it !in missingSet && results[it] != null }
            .groupBy { results[it]!!.sourceId }
        hitsBySource.forEach { (sourceId, indices) ->
            val channelIds = indices.map { results[it]!!.channelId }.distinct()
            val icons = epgRoomEngine.channelIconUrls(sourceId, channelIds)
            indices.forEach { i ->
                val current = results[i]!!
                results[i] = current.copy(iconUrl = icons[current.channelId])
            }
        }

        // TramaLog llama a android.util.Log sin guardas -- inofensivo en la app real, pero
        // rompe con "Method d in android.util.Log not mocked" en los tests JVM puros de este
        // módulo (sin Robolectric, ver EpgLoaderTest). Mismo criterio que ya usa EpgMetrics.log:
        // la instrumentación nunca debe poder romper el flujo real ni los tests.
        try {
            TramaLog.d(
                TAG,
                "[EPG-RESOLUTION] channels=${items.size} dbHits=$dbHits negativeHits=$negativeHits " +
                    "misses=$misses stale=$staleCount matchingTime=${matchTimeMs}ms loadTime=${readTimeMs}ms " +
                    "saveTime=${writeTimeMs}ms totalTime=${EpgMetrics.elapsedMs(overallStart)}ms"
            )
        } catch (_: Throwable) {
        }
        EpgMetrics.log(
            "GUIDE_TIMING", null,
            "playlist" to playlistId,
            "resolutionLookup" to readTimeMs,
            "onDemandMatching" to matchTimeMs,
            "channelsAlreadyResolved" to dbHits,
            "channelsResolvedOnDemand" to newlyMatched,
            "channelsUnresolved" to (negativeHits + newlyUnresolved)
        )
        return ResolveBatchOutcome(
            results = results.toList(),
            dbHits = dbHits,
            negativeHits = negativeHits,
            newlyMatched = newlyMatched,
            newlyUnresolved = newlyUnresolved,
            resolutionLookupMs = readTimeMs,
            matchingMs = matchTimeMs,
            persistenceMs = writeTimeMs
        )
    }

    /**
     * Firma de los campos que realmente usa el matching (ver EpgChannelMatcher.roomAliasKeys) en
     * el momento de resolver. channelKey se basa en streamId/url/name -- un canal puede
     * reimportarse con el mismo streamId pero tvg-id/tvg-name distintos, lo que no cambiaría
     * channelKey pero sí el resultado correcto del matching. Comparar también esta firma evita
     * reutilizar una resolución que ya no corresponde a esos datos.
     */
    private fun matchInputKey(item: AnalyzedItem): String =
        "${item.tvgId.orEmpty()}${item.tvgName.orEmpty()}${item.name}"

    private suspend fun enabledSources(playlistId: Long): List<EpgSourceEntity> {
        return epgSourceRepository.getSources(playlistId)
            .filter { it.enabled && it.url.isNotBlank() }
            .sortedBy { it.position }
    }

    /**
     * Cierra el pipeline de actualización: matching proactivo de TODOS los canales IPTV de
     * [playlistId] contra el índice EPG recién escrito en Room, persistencia de
     * `epg_channel_resolutions`, y SOLO ENTONCES publicación de la nueva revisión ("EPG READY").
     *
     * Orden crítico (auditoría EPG, "no cada vez que abres la guía"): antes esto se limitaba a
     * bumpear la revisión aquí mismo, así que la señal "EPG READY" salía ANTES de que ningún
     * canal se hubiera resuelto contra el índice nuevo -- el primer `resolveChannelRefs` de la
     * guía (o del slider, o del zapeo) tras cada refresco pagaba entonces el matching completo de
     * los canales visibles, en el hilo de quien estuviera abriendo la pantalla en ese momento. La
     * revisión que se reserva aquí ([nextRevision]) no se publica en [playlistRevisions] (ni se
     * emite en [indexRevisions]) hasta que el matching proactivo y su persistencia han terminado
     * -- así que cuando por fin se publica, ya no queda nada por resolver bajo demanda salvo
     * casos legítimos (canal añadido después de este refresco, cambio de tvg-id detectado vía
     * `matchInputKey`, etc.), que siguen cayendo a [resolveChannelRefs] normalmente.
     *
     * [sources] vacío (todas las fuentes de la playlist deshabilitadas) no hace matching -- no
     * hay contra qué resolver -- pero SÍ publica revisión: las resoluciones existentes deben
     * quedar stale para no seguir sirviendo EPG de una fuente que ya no está activa.
     */
    suspend fun finalizeUpdate(playlistId: Long, sources: List<EpgSourceEntity>) {
        ensureRevisionsRestored()
        val overallStart = EpgMetrics.now()
        if (sources.isEmpty()) {
            bumpIndexRevision(playlistId)
            return
        }
        val nextRevision = revisionCounter.incrementAndGet()
        val stats = resolveAllChannelsProactively(playlistId, sources, nextRevision)
        playlistRevisions[playlistId] = nextRevision
        _indexRevisions.update { it + 1L }
        EpgMetrics.log(
            "EPG_TIMING", EpgMetrics.elapsedMs(overallStart),
            "playlist" to playlistId, "phase" to "epgReady", "revision" to nextRevision,
            "proactiveMatching" to stats.matchingMs, "resolutionPersistence" to stats.persistenceMs,
            "channelsResolved" to stats.matched, "channelsMatchedProactively" to stats.matched,
            "channelsUnresolved" to stats.unresolved, "batches" to stats.batches
        )
    }

    /**
     * Resuelve TODOS los canales IPTV de [playlistId] (no solo los visibles en pantalla) contra
     * el índice EPG que [sources] representa, y persiste el resultado -- para que abrir la guía,
     * el slider de Inicio o hacer zapping después de este refresco encuentre la resolución ya
     * hecha en vez de tener que calcularla.
     *
     * Reutiliza exactamente el mismo camino de matching que el bajo demanda
     * ([resolveChannelRefsInternal] -> [EpgRoomEngine.resolveChannels]) -- no hay una segunda
     * estrategia de matching, solo un momento distinto (y una revisión explícita, [revision],
     * todavía sin publicar) para ejecutarla.
     *
     * Paginado en lotes de [PROACTIVE_BATCH_SIZE] vía [ChannelDao.getByPlaylist] (misma consulta
     * indexada que ya usa `PlaylistRepository.forEachCachedChannel`): nunca mantiene en memoria
     * más que un lote a la vez, seguro para playlists de miles de canales en Android TV.
     */
    internal suspend fun resolveAllChannelsProactively(
        playlistId: Long,
        sources: List<EpgSourceEntity>,
        revision: Long
    ): ProactiveMatchStats {
        var offset = 0
        var totalChannels = 0
        var matched = 0
        var unresolved = 0
        var matchingMs = 0L
        var persistenceMs = 0L
        var batches = 0
        while (true) {
            val batch = channelDao.getByPlaylist(playlistId, PROACTIVE_BATCH_SIZE, offset)
            if (batch.isEmpty()) break
            val items = batch.map { it.toAnalyzedItem() }
            val outcome = resolveChannelRefsInternal(playlistId, items, revision)
            totalChannels += items.size
            matched += outcome.newlyMatched
            unresolved += outcome.negativeHits + outcome.newlyUnresolved
            matchingMs += outcome.matchingMs
            persistenceMs += outcome.persistenceMs
            batches++
            offset += batch.size
        }
        EpgMetrics.log(
            "proactiveMatching", matchingMs,
            "playlist" to playlistId, "channels" to totalChannels, "batches" to batches,
            "matched" to matched, "unresolved" to unresolved
        )
        return ProactiveMatchStats(
            total = totalChannels,
            matched = matched,
            unresolved = unresolved,
            matchingMs = matchingMs,
            persistenceMs = persistenceMs,
            batches = batches
        )
    }

    internal data class ProactiveMatchStats(
        val total: Int,
        val matched: Int,
        val unresolved: Int,
        val matchingMs: Long,
        val persistenceMs: Long,
        val batches: Int
    )

    companion object {
        private const val TAG = "EpgChannelResolver"

        /** Mismo tamaño que [com.trama.trama.data.repository.CatalogIngestionConstants.QUERY_BATCH]
         *  (paginación ya establecida del catálogo) -- sin cargar todos los canales de la
         *  playlist en memoria de golpe durante el matching proactivo. */
        private const val PROACTIVE_BATCH_SIZE = com.trama.trama.data.repository.CatalogIngestionConstants.QUERY_BATCH
    }
}

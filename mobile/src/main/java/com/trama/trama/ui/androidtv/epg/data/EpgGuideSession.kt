package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.model.EpgChannelItem
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Guía EPG canvas, Fase 3: SESIÓN de datos de la guía. Es el "adaptador de lectura" entre la capa
 * de datos existente (a través de los puertos de [EpgGuideSources]) y [EpgGuideSnapshot], que es lo
 * único que ven geometría, navegador y Canvas.
 *
 * Reglas:
 *  - Canales por páginas keyset, APPEND-ONLY dentro de la sesión: el índice N es siempre el mismo
 *    canal (identidad = clave compuesta de Trama). Solo [restart] cambia el conjunto de filas.
 *  - Programas por BLOQUES de tiempo fijos ([EpgGuideConfig.programBlockMs], alineados en epoch)
 *    alrededor del instante seleccionado, para las filas cercanas a la selección. La adquisición
 *    NO depende del tamaño del viewport: el viewport solo pinta.
 *  - Origen temporal fijo por sesión. La cobertura (límites reales de Room) solo acota el scroll.
 *  - Versión de datos nueva (swap atómico): se vacía la caché de bloques, se vuelven a pedir los
 *    bloques necesarios y las filas conservan lo que mostraban hasta que llegue lo nuevo. Nunca se
 *    publica una instantánea vacía ni cambia el origen.
 *
 * Todo el estado mutable se toca únicamente en [dispatcher] (un solo hilo lógico); las consultas
 * suspenden en la capa de datos (IO). Las peticiones tras navegar se agrupan ([EpgGuideConfig.loadCoalesceMs]).
 */
class EpgGuideSession(
    private val config: EpgGuideConfig,
    private val channels: EpgChannelSource,
    private val refs: EpgRefSource,
    private val programs: EpgProgramSource,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val log: (event: String, fields: Map<String, Any?>) -> Unit = { _, _ -> }
) {
    private class Row(
        val channel: EpgChannelItem,
        val source: EpgSourceChannel,
        var ref: EpgChannelRef?,
        var offsetMs: Long,
        val blocks: HashMap<Long, List<TvProgram>> = HashMap(),
        var items: List<EpgProgramItem> = emptyList()
    )

    private val rows = ArrayList<Row>()
    private var channelItems: List<EpgChannelItem> = emptyList()
    private var sessionId = 0L
    private var categoryId = ""
    private var originMs = 0L
    private var coverage = EpgTimeRange(0L, 0L)
    private var dataVersion = 0L
    private var versionSeen = false
    private var cursor: Any? = null
    private var hasMore = true
    private var pageLoading = false
    private var selectedRow = 0
    private var selectedInstant = 0L
    private var lastVisibleRow = -1
    private val inFlight = HashMap<Long, HashSet<Int>>() // bloque → filas en carga
    private var demandJob: Job? = null
    private var versionJob: Job? = null

    private val _snapshots = MutableStateFlow(EpgGuideSnapshot.empty(0L, 0L, EpgTimeRange(0L, 0L), 0L))
    val snapshots: StateFlow<EpgGuideSnapshot> = _snapshots.asStateFlow()

    // ------------------------------------------------------------------ ciclo de vida

    fun start(categoryId: String, initialInstantMs: Long) {
        scope.launch(dispatcher) { restartInternal(categoryId, initialInstantMs) }
        if (versionJob == null) {
            versionJob = scope.launch(dispatcher) {
                programs.version.collect { version -> onVersion(version) }
            }
        }
    }

    /** Sesión nueva (otra categoría o catálogo): filas nuevas, origen nuevo. */
    fun restart(categoryId: String, instantMs: Long) {
        scope.launch(dispatcher) { restartInternal(categoryId, instantMs) }
    }

    fun close() {
        demandJob?.cancel()
        versionJob?.cancel()
    }

    /**
     * Carga páginas de canales de la sesión actual hasta que [channelId] esté entre las filas (o no
     * queden más). Así la guía puede abrir en el último canal reproducido aunque esté lejos de la
     * primera página. Se aborta si la sesión cambia (otra categoría) o tras [MAX_REVEAL_PAGES].
     */
    fun revealChannel(channelId: String) {
        scope.launch(dispatcher) {
            val session = sessionId
            var guard = 0
            while (session == sessionId && hasMore && guard < MAX_REVEAL_PAGES &&
                rows.none { it.channel.id == channelId }
            ) {
                if (pageLoading) delay(REVEAL_WAIT_MS) else { loadNextPage(); guard++ }
            }
        }
    }

    /** Canal fuente de una fila (para reproducir). Solo desde el hilo de [dispatcher]. */
    fun sourceChannel(rowIndex: Int): EpgSourceChannel? = rows.getOrNull(rowIndex)?.source

    // ------------------------------------------------------------------ entradas desde la navegación

    fun onSelectionChanged(rowIndex: Int, instantMs: Long) {
        scope.launch(dispatcher) {
            selectedRow = rowIndex
            selectedInstant = instantMs
            scheduleDemand()
            maybeLoadNextPage()
        }
    }

    fun onVisibleRows(firstRow: Int, lastRow: Int) {
        scope.launch(dispatcher) {
            lastVisibleRow = lastRow
            maybeLoadNextPage()
        }
    }

    // ------------------------------------------------------------------ interno (solo en dispatcher)

    private suspend fun restartInternal(categoryId: String, instantMs: Long) {
        demandJob?.cancel()
        sessionId++
        this.categoryId = categoryId
        rows.clear()
        channelItems = emptyList()
        inFlight.clear()
        cursor = null
        hasMore = true
        pageLoading = false
        selectedRow = 0
        selectedInstant = instantMs
        lastVisibleRow = -1
        originMs = Math.floorDiv(instantMs, HOUR_MS) * HOUR_MS
        coverage = EpgTimeRange(instantMs - config.fallbackCoverageBehindMs, instantMs + config.fallbackCoverageAheadMs)
        publish()
        log("sessionStart", mapOf("session" to sessionId, "category" to categoryId, "origin" to originMs))
        try {
            channels.prepare()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("prepareFailed", mapOf("error" to e.toString()))
        }
        loadNextPage()
        // Prefetch de la segunda página: el usuario baja enseguida.
        if (hasMore) loadNextPage()
    }

    private suspend fun loadNextPage() {
        if (!hasMore || pageLoading) return
        pageLoading = true
        val session = sessionId
        try {
            val page = channels.loadPage(categoryId, cursor, config.channelPageSize)
            if (session != sessionId) return
            val resolved = resolveRefs(page.channels)
            val known = rows.mapTo(HashSet()) { it.channel.id }
            var appended = 0
            page.channels.forEachIndexed { i, source ->
                if (!known.add(source.id)) return@forEachIndexed
                val index = rows.size
                rows += Row(
                    channel = EpgChannelItem(id = source.id, name = source.name, logoUrl = source.logoUrl, index = index),
                    source = source,
                    ref = resolved[i],
                    offsetMs = refs.offsetMs(source.playlistId, source.item)
                )
                appended++
            }
            cursor = page.nextCursor
            hasMore = page.hasMore && page.nextCursor != null
            channelItems = rows.map { it.channel }
            log("pageLoaded", mapOf("rows" to rows.size, "appended" to appended, "hasMore" to hasMore))
            if (rows.size == appended) refreshCoverage()
            publish()
            scheduleDemand()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("pageFailed", mapOf("error" to e.toString()))
        } finally {
            if (session == sessionId) pageLoading = false
        }
    }

    private suspend fun resolveRefs(sources: List<EpgSourceChannel>): List<EpgChannelRef?> {
        val result = arrayOfNulls<EpgChannelRef>(sources.size)
        sources.withIndex().groupBy { it.value.playlistId }.forEach { (playlistId, group) ->
            val resolved = try {
                refs.resolve(playlistId, group.map { it.value.item })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("resolveFailed", mapOf("playlist" to playlistId, "error" to e.toString()))
                List(group.size) { null }
            }
            group.forEachIndexed { i, indexed -> result[indexed.index] = resolved.getOrNull(i) }
        }
        return result.toList()
    }

    private fun maybeLoadNextPage() {
        if (!hasMore || pageLoading) return
        val trigger = maxOf(selectedRow, lastVisibleRow)
        if (trigger >= rows.size - config.channelPageThreshold) {
            scope.launch(dispatcher) { loadNextPage() }
        }
    }

    private suspend fun refreshCoverage() {
        val sourceIds = rows.mapNotNull { it.ref?.sourceId }.distinct()
        if (sourceIds.isEmpty()) return
        try {
            val range = programs.availableRange(sourceIds) ?: return
            if (range.latestEndMs > range.earliestStartMs) {
                coverage = EpgTimeRange(range.earliestStartMs, range.latestEndMs)
                log("coverage", mapOf("start" to coverage.startMs, "end" to coverage.endMs))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("coverageFailed", mapOf("error" to e.toString()))
        }
    }

    private suspend fun onVersion(version: Long) {
        if (!versionSeen) {
            versionSeen = true
            dataVersion = version
            return
        }
        if (version == dataVersion) return
        dataVersion = version
        log("versionChanged", mapOf("version" to version, "rows" to rows.size))
        // Caché de bloques fuera; lo pintado se conserva hasta que llegue lo nuevo.
        inFlight.clear()
        rows.forEach { it.blocks.clear() }
        // La resolución canal → EPG puede haber cambiado con la ingesta: se recalcula por lotes.
        val sources = rows.map { it.source }
        val resolved = resolveRefs(sources)
        rows.forEachIndexed { i, row -> row.ref = resolved[i] }
        refreshCoverage()
        publish()
        scheduleDemand()
    }

    private fun scheduleDemand() {
        demandJob?.cancel()
        demandJob = scope.launch(dispatcher) {
            delay(config.loadCoalesceMs)
            loadDemand()
        }
    }

    /** Bloques × filas necesarios alrededor de la selección que aún no están cargados ni en vuelo. */
    private fun loadDemand() {
        if (rows.isEmpty()) return
        val first = (selectedRow - config.programRowsAround).coerceAtLeast(0)
        val last = (selectedRow + config.programRowsAround).coerceAtMost(rows.size - 1)
        val block = config.programBlockMs
        val fromBlock = Math.floorDiv(selectedInstant - config.programBehindMs, block) * block
        val toBlock = Math.floorDiv(selectedInstant + config.programAheadMs, block) * block
        var blockStart = fromBlock
        var rebuiltWithoutRef = false
        while (blockStart <= toBlock) {
            if (blockStart + block > coverage.startMs && blockStart < coverage.endMs) {
                val needed = ArrayList<Int>()
                for (i in first..last) {
                    val row = rows[i]
                    if (row.blocks.containsKey(blockStart)) continue
                    if (row.ref == null) {
                        // Canal sin EPG asignada: no hay nada que pedir, pero se marca el bloque
                        // como "cargado vacío" para que EpgRowProgramsBuilder rellene "Sin
                        // información" con el mismo criterio que un canal con EPG que se queda sin
                        // programación (ver EpgRowProgramsBuilder.addGap), sin tocar la red.
                        row.blocks[blockStart] = emptyList()
                        rebuildRow(row)
                        rebuiltWithoutRef = true
                        continue
                    }
                    if (inFlight[blockStart]?.contains(i) == true) continue
                    needed += i
                }
                if (needed.isNotEmpty()) launchBlockLoad(blockStart, needed)
            }
            blockStart += block
        }
        if (rebuiltWithoutRef) publish()
        evictFarRows()
    }

    private fun launchBlockLoad(blockStart: Long, rowIndices: List<Int>) {
        inFlight.getOrPut(blockStart) { HashSet() }.addAll(rowIndices)
        val session = sessionId
        val version = dataVersion
        val refsToLoad = rowIndices.mapNotNull { rows[it].ref }.distinct()
        scope.launch(dispatcher) {
            try {
                val result = programs.programsFor(refsToLoad, blockStart, blockStart + config.programBlockMs)
                if (session != sessionId || version != dataVersion) return@launch
                for (i in rowIndices) {
                    val row = rows.getOrNull(i) ?: continue
                    val ref = row.ref ?: continue
                    row.blocks[blockStart] = result[ref].orEmpty()
                    rebuildRow(row)
                }
                log("blockLoaded", mapOf("block" to blockStart, "rows" to rowIndices.size, "refs" to refsToLoad.size, "programs" to result.values.sumOf { it.size }))
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("blockFailed", mapOf("block" to blockStart, "error" to e.toString()))
            } finally {
                inFlight[blockStart]?.let { set -> set.removeAll(rowIndices.toSet()); if (set.isEmpty()) inFlight.remove(blockStart) }
            }
        }
    }

    private fun rebuildRow(row: Row) {
        row.items = EpgRowProgramsBuilder.build(row.channel.id, row.blocks, config.programBlockMs, row.offsetMs, config.gapMinMs)
    }

    /** Acota la memoria: filas con bloques cargadas más lejanas a la selección pierden su caché. */
    private fun evictFarRows() {
        val loaded = rows.indices.filter { rows[it].blocks.isNotEmpty() }
        if (loaded.size <= config.programCacheMaxRows) return
        val excess = loaded.size - config.programCacheMaxRows
        loaded.sortedByDescending { kotlin.math.abs(it - selectedRow) }.take(excess).forEach { i ->
            rows[i].blocks.clear()
            rows[i].items = emptyList()
        }
        publish()
    }

    private fun publish() {
        _snapshots.value = EpgGuideSnapshot(
            sessionId = sessionId,
            timelineOriginMs = originMs,
            coverage = coverage,
            channels = channelItems,
            programs = rows.map { it.items },
            dataVersion = dataVersion,
            hasMoreChannels = hasMore
        )
    }

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
        const val MAX_REVEAL_PAGES = 60
        const val REVEAL_WAIT_MS = 50L
    }
}

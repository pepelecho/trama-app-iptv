package com.trama.trama.data.repository

import com.trama.trama.data.epg.EpgChannelResolutionStore
import com.trama.trama.data.epg.EpgChannelResolver
import com.trama.trama.data.epg.EpgDataVersion
import com.trama.trama.data.epg.EpgIngestPipeline
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.EpgDiskCacheStore
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.core.util.ChannelOptionsKey
import kotlinx.coroutines.flow.StateFlow

/**
 * Room es la única fuente para toda la EPG: "programa actual/siguiente/rango/diaria/pantalla
 * de canal" (`resolveChannelEpg`/`resolveChannelsEpg`), resolución de id de canal
 * (`resolveChannelId`) y búsqueda de programas (`searchPrograms`) —
 * retiro completo de LEGACY.
 *
 * Reestructuración de la guía, Etapa 1: la ingesta (descarga → staging → validación → swap
 * atómico) vive en [EpgIngestPipeline]; aquí solo se orquesta por playlist: qué fuentes
 * refrescar, el matching proactivo posterior ([EpgChannelResolver.finalizeUpdate]) y la
 * publicación de [EpgDataVersion] -- que SOLO avanza cuando alguna fuente promovió datos nuevos
 * ([EpgIngestPipeline.Result.Promoted]); un 304, un fallo, un rechazo o un descarte no la mueven.
 * `indexRevisions` sigue funcionando exactamente igual que antes para sus consumidores actuales.
 *
 * El matching canal-IPTV -> canal-EPG y su persistencia/revisión viven en [EpgChannelResolver]
 * (ver [resolver]) -- separado de esta clase para poder probarse en JVM puro sin
 * [EpgDiskCacheStore] (necesita `Context`). La API pública de este servicio no cambia por eso.
 */
class TvEpgService(
    private val epgSourceRepository: EpgSourceRepository,
    private val epgDiskCache: EpgDiskCacheStore,
    private val ingestPipeline: EpgIngestPipeline,
    private val epgRoomEngine: EpgRoomEngine,
    private val channelOptionsStore: ChannelOptionsStore,
    private val dataVersion: EpgDataVersion,
    resolutionStore: EpgChannelResolutionStore,
    channelDao: ChannelDao
) {

    private val resolver = EpgChannelResolver(
        epgSourceRepository = epgSourceRepository,
        epgRoomEngine = epgRoomEngine,
        resolutionStore = resolutionStore,
        channelDao = channelDao
    )

    val indexRevisions: StateFlow<Long> = resolver.indexRevisions

    /** Ver [EpgDataVersion]. Preparado para la guía nueva (Etapa 2); sin consumidores todavía. */
    val epgDataVersion: StateFlow<Long> = dataVersion.version

    /** Ver [EpgChannelResolver.revisionFor]. */
    fun revisionFor(playlistId: Long): Long = resolver.revisionFor(playlistId)

    /** Config de fuentes EPG cambiada (habilitar/deshabilitar/reordenar/añadir/quitar): puede
     *  cambiar qué fuente gana el matching aunque no se haya reindexado ningún XMLTV, así que
     *  las resoluciones persistidas de ESA playlist deben quedar stale igual que con un
     *  reindexado real -- pero solo las de esa playlist, ver [EpgChannelResolver.revisionFor]. */
    suspend fun bumpIndexRevision(playlistId: Long) = resolver.bumpIndexRevision(playlistId)

    /**
     * Precarga de una fuente recién añadida/editada (sin matching proactivo, como antes). Si
     * promueve datos nuevos, publica [EpgDataVersion]: es un commit real y válido.
     */
    suspend fun preloadSource(source: EpgSourceEntity, userAgent: String?) {
        val result = ingestPipeline.refresh(source, userAgent, force = true)
        if (shouldPublishDataVersion(listOf(result))) dataVersion.bump()
    }

    suspend fun resolveChannelEpg(
        playlistId: Long,
        item: AnalyzedItem,
        fullHistory: Boolean = false
    ): EpgRoomEngine.ChannelEpg? {
        val resolved = resolver.resolveChannelRefs(playlistId, listOf(item)).firstOrNull() ?: return null
        val programs = if (fullHistory) {
            epgRoomEngine.allPrograms(resolved)
        } else {
            epgRoomEngine.upcomingPrograms(resolved)
        }
        if (programs.isEmpty()) return null
        return EpgRoomEngine.ChannelEpg(
            iconUrl = resolved.iconUrl,
            programs = applyChannelEpgOffset(playlistId, item, programs)
        )
    }

    suspend fun resolveChannelsEpg(
        playlistId: Long,
        items: List<AnalyzedItem>
    ): List<EpgRoomEngine.ChannelEpg?> {
        if (items.isEmpty()) return emptyList()
        val resolved = resolver.resolveChannelRefs(playlistId, items)
        val nowMs = System.currentTimeMillis()
        val programsByKey = mutableMapOf<Pair<Long, String>, List<TvProgram>>()
        val programQueryStart = EpgMetrics.now()
        resolved.filterNotNull().groupBy { it.sourceId }.forEach { (sourceId, group) ->
            val channelIds = group.map { it.channelId }.distinct()
            val programs = epgRoomEngine.upcomingProgramsForChannels(sourceId, channelIds, nowMs)
            group.forEach { channel ->
                programsByKey[channel.sourceId to channel.channelId] = programs[channel.channelId].orEmpty()
            }
        }
        EpgMetrics.log(
            "GUIDE_TIMING", null,
            "playlist" to playlistId, "programmeQuery" to EpgMetrics.elapsedMs(programQueryStart),
            "channels" to items.size
        )
        return items.mapIndexed { index, item ->
            val channel = resolved[index] ?: return@mapIndexed null
            val programs = programsByKey[channel.sourceId to channel.channelId].orEmpty()
            if (programs.isEmpty()) {
                null
            } else {
                EpgRoomEngine.ChannelEpg(
                    iconUrl = channel.iconUrl,
                    programs = applyChannelEpgOffset(playlistId, item, programs)
                )
            }
        }
    }

    /**
     * Desplazamiento de tiempo EPG por canal (Opciones de canal): corrige canales cuya fuente
     * EPG declara la programación con un desfase fijo respecto a la hora real. Se aplica aquí,
     * en el único punto que resuelve la EPG de un canal, para que cubra automáticamente guía TV,
     * OSD del reproductor, slider de Inicio, catchup y canales de deportes.
     */
    private fun applyChannelEpgOffset(
        playlistId: Long,
        item: AnalyzedItem,
        programs: List<TvProgram>
    ): List<TvProgram> {
        val offsetMs = channelEpgOffsetMs(playlistId, item)
        if (offsetMs == 0L) return programs
        return programs.map { it.copy(startTime = it.startTime + offsetMs, endTime = it.endTime + offsetMs) }
    }

    /**
     * Reestructuración de la guía, Etapa 2 (passthrough): el MISMO desfase EPG por canal que
     * aplica [applyChannelEpgOffset], en ms, para que la guía nueva lo aplique a los programas que
     * carga por ventana sin duplicar la regla (misma clave `ChannelOptionsKey`, misma tienda).
     */
    fun channelEpgOffsetMs(playlistId: Long, item: AnalyzedItem): Long {
        val optionsKey = ChannelOptionsKey.build(playlistId, item, resolvedUrl = null)
        return channelOptionsStore.getEpgOffsetMinutes(optionsKey) * 60_000L
    }

    /**
     * Reestructuración de la guía, Etapa 2 (passthrough): resolución canal → canal EPG por lote,
     * exactamente la de [EpgChannelResolver.resolveChannelRefs] (persistida, por revisión de
     * playlist). La guía nueva la usa por página para conocer la ref EPG de cada fila; los
     * programas los pide aparte por ventana (`EpgWindowEngine`).
     */
    suspend fun resolveChannelRefs(
        playlistId: Long,
        items: List<AnalyzedItem>
    ): List<EpgRoomEngine.ResolvedChannel?> = resolver.resolveChannelRefs(playlistId, items)

    suspend fun resolveChannelId(
        playlistId: Long,
        item: AnalyzedItem
    ): String? = resolver.resolveChannelRefs(playlistId, listOf(item)).firstOrNull()?.channelId

    /** `true` si alguna fuente EPG activa de la playlist tiene guía indexada de verdad. Una fuente
     *  configurada pero vacía (URL que no devuelve nada, descarga fallida) no cuenta. */
    suspend fun hasIndexedEpg(playlistId: Long): Boolean =
        enabledSources(playlistId).any { epgRoomEngine.hasIndexedChannels(it.id) }

    /** Fuentes EPG activas de la playlist, en orden de prioridad -- las que recorre la búsqueda. */
    suspend fun searchableSourceIds(playlistId: Long): List<Long> = enabledSources(playlistId).map { it.id }

    /** Búsqueda de programas por título en UNA fuente, por tramos -- ver
     *  [EpgRoomEngine.searchProgramsInSource]. [minEndTime] fijo entre tramos de una misma
     *  búsqueda, para que el `offset` siga refiriéndose al mismo conjunto de filas. */
    suspend fun searchProgramsInSource(
        sourceId: Long,
        normalizedQuery: String,
        limit: Int,
        offset: Int,
        minEndTime: Long
    ): List<EpgRoomEngine.ProgramSearchHit> =
        epgRoomEngine.searchProgramsInSource(sourceId, normalizedQuery, limit, offset, minEndTime)

    /**
     * `playlistId` ya no se usa aquí (no queda ninguna caché en memoria que limpiar): se
     * mantiene en la firma porque `PlaylistEditorFragment.kt` (fuera de alcance) sigue
     * llamando a este método con ambos argumentos.
     */
    @Suppress("UNUSED_PARAMETER")
    fun invalidateSource(sourceId: Long, playlistId: Long) {
        epgDiskCache.delete(sourceId)
    }

    private suspend fun enabledSources(playlistId: Long): List<EpgSourceEntity> {
        return epgSourceRepository.getSources(playlistId)
            .filter { it.enabled && it.url.isNotBlank() }
            .sortedBy { it.position }
    }

    /**
     * Refresco periódico (worker / arranque): cada fuente decide en el pipeline si le toca
     * (intervalo) y si el servidor tiene algo nuevo (304). El matching proactivo y la versión
     * de datos solo se publican si alguna fuente promovió datos nuevos.
     */
    suspend fun refreshDueSources(
        playlistId: Long,
        userAgent: String?,
        /** `true` al abrir la app: es cuando tocan las fuentes con "Actualizar al abrir la app". */
        onAppLaunch: Boolean = false
    ): Boolean {
        val start = EpgMetrics.now()
        val sources = enabledSources(playlistId)
        val results = sources.map { source ->
            ingestPipeline.refresh(source, userAgent, force = false, onAppLaunch = onAppLaunch)
        }
        val refreshed = shouldPublishDataVersion(results)
        if (refreshed) {
            resolver.finalizeUpdate(playlistId, sources)
            dataVersion.bump()
        }
        EpgMetrics.log(
            "refreshDueSources", EpgMetrics.elapsedMs(start),
            "playlist" to playlistId, "refreshed" to refreshed
        )
        return refreshed
    }

    /**
     * Refresco manual (Opciones): fuerza la descarga de todas las fuentes, ignorando el intervalo.
     * [onProgress] se llama tras cada fuente resuelta (`completed`/`total` en nº de fuentes, no de
     * programas -- misma granularidad que ya usan Opciones para el refresco de canales, ver
     * [PlaylistRefreshJobStore]) para que la pantalla que llama pueda mostrar un "Actualizando EPG
     * X%" en vez de un spinner indeterminado. Por defecto no hace nada, así que las llamadas ya
     * existentes no cambian de comportamiento.
     */
    suspend fun refreshAllSources(
        playlistId: Long,
        userAgent: String?,
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): EpgRefreshResult {
        val start = EpgMetrics.now()
        val sources = enabledSources(playlistId)
        if (sources.isEmpty()) {
            return EpgRefreshResult(noSources = true)
        }

        val results = sources.mapIndexed { index, source ->
            val result = ingestPipeline.refresh(source, userAgent, force = true)
            onProgress(index + 1, sources.size)
            result
        }
        val successCount = results.count { countsAsSuccess(it) }
        val failCount = results.size - successCount

        if (shouldPublishDataVersion(results)) {
            resolver.finalizeUpdate(playlistId, sources)
            dataVersion.bump()
        }

        EpgMetrics.log(
            "refreshAllSources", EpgMetrics.elapsedMs(start),
            "playlist" to playlistId, "success" to successCount, "fail" to failCount
        )
        return EpgRefreshResult(
            successCount = successCount,
            failCount = failCount
        )
    }

    data class EpgRefreshResult(
        val noSources: Boolean = false,
        val successCount: Int = 0,
        val failCount: Int = 0
    ) {
        val isFullSuccess: Boolean
            get() = !noSources && failCount == 0 && successCount > 0
    }

    companion object {
        private const val TAG = "TvEpgService"

        /**
         * [EpgDataVersion] solo avanza tras un commit real y válido: únicamente
         * [EpgIngestPipeline.Result.Promoted]. Función pura para poder demostrarlo en JVM
         * (`TvEpgServiceDataVersionTest`) sin construir el servicio entero.
         */
        fun shouldPublishDataVersion(results: Collection<EpgIngestPipeline.Result>): Boolean =
            results.any { it is EpgIngestPipeline.Result.Promoted }

        /**
         * Para el contador del refresco manual: la fuente está al día (promovida, sin cambios en
         * el servidor, ya refrescada por otro intento, o superada por una descarga más reciente)
         * frente a un fallo real (descarga, parseo o validación).
         */
        fun countsAsSuccess(result: EpgIngestPipeline.Result): Boolean = when (result) {
            is EpgIngestPipeline.Result.Promoted,
            EpgIngestPipeline.Result.NotModified,
            EpgIngestPipeline.Result.AlreadyFresh,
            is EpgIngestPipeline.Result.Discarded -> true
            EpgIngestPipeline.Result.NotDue,
            is EpgIngestPipeline.Result.Skipped,
            is EpgIngestPipeline.Result.Rejected,
            is EpgIngestPipeline.Result.Failed -> false
        }
    }
}

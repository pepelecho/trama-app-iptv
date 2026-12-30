package com.trama.trama.data.epg

import androidx.sqlite.db.SimpleSQLiteQuery
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.search.SearchTextMatcher
import com.trama.trama.ui.content.model.TvProgram
import java.time.Instant
import java.time.ZoneId

/**
 * Fuente única de la EPG: "programa
 * actual/siguiente/rango/diaria/pantalla de canal", resolución de id de canal y búsqueda de
 * programas — sin LEGACY de respaldo ni comparación, el sistema antiguo (`EpgPlaylistIndex`,
 * el índice en memoria que lo alimentaba) se eliminó por completo.
 *
 * El matching canal↔alias se apoya en `epg_aliases`, la tabla que rellena [EpgRoomMirror]
 * reutilizando (sin modificarlo) `EpgChannelMatcher.buildAliasToChannelId`. Como esa tabla ya
 * incluye la forma normalizada del propio id de canal como uno de sus alias, una única
 * consulta por alias cubre tanto el caso de id exacto como el de id normalizado.
 */
class EpgRoomEngine(
    private val epgChannelDao: EpgChannelDao,
    private val epgAliasDao: EpgAliasDao,
    private val epgProgrammeDao: EpgProgrammeDao
) {

    /** Fuente + canal ya resueltos, para reutilizar entre varias consultas sobre el mismo canal. */
    data class ResolvedChannel(
        val sourceId: Long,
        val channelId: String,
        val iconUrl: String?
    )

    data class ChannelEpg(
        val iconUrl: String?,
        val programs: List<TvProgram>
    )

    data class ProgramSearchHit(
        /** Fuente EPG del acierto: junto con [channelId] identifica el canal EPG (dos fuentes
         *  pueden compartir `channelId` con programación distinta). */
        val sourceId: Long,
        val channelId: String,
        val channelName: String,
        val channelIconUrl: String?,
        val program: TvProgram
    )

    /**
     * Recorre las fuentes en el mismo orden de prioridad que usaba el sistema antiguo, y se
     * queda en la PRIMERA fuente donde el canal resuelve — no salta a la siguiente fuente solo
     * porque esa no tenga programación en este momento.
     */
    suspend fun resolveChannel(sources: List<EpgSourceEntity>, item: AnalyzedItem): ResolvedChannel? {
        for (source in sources) {
            val channelId = resolveChannelId(source.id, item) ?: continue
            val channel = epgChannelDao.getBySourceAndChannel(source.id, channelId)
            return ResolvedChannel(sourceId = source.id, channelId = channelId, iconUrl = channel?.iconUrl)
        }
        return null
    }

    /**
     * Igual que [resolveChannel], pero para un lote: una query `IN` de alias por fuente en
     * vez de una cascada por canal. Preserva el orden de [items]; los no resueltos quedan null.
     */
    suspend fun resolveChannels(
        sources: List<EpgSourceEntity>,
        items: List<AnalyzedItem>
    ): List<ResolvedChannel?> {
        if (items.isEmpty()) return emptyList()
        val results = arrayOfNulls<ResolvedChannel>(items.size)
        val pending = items.indices.toMutableSet()
        val keysByIndex = items.map { EpgChannelMatcher.roomAliasKeys(it) }

        for (source in sources) {
            if (pending.isEmpty()) break
            val pendingIndices = pending.toList()
            val aliases = pendingIndices.flatMap { keysByIndex[it] }.distinct()
            if (aliases.isEmpty()) continue

            val aliasHits = lookupAliases(source.id, aliases)
            val matched = LinkedHashMap<Int, String>()
            for (index in pendingIndices) {
                for (alias in keysByIndex[index]) {
                    val channelId = aliasHits[alias] ?: continue
                    matched[index] = channelId
                    break
                }
            }
            if (matched.isEmpty()) continue

            val uniqueIds = matched.values.distinct()
            val channels = lookupChannels(source.id, uniqueIds)
            for ((index, channelId) in matched) {
                results[index] = ResolvedChannel(
                    sourceId = source.id,
                    channelId = channelId,
                    iconUrl = channels[channelId]?.iconUrl
                )
                pending.remove(index)
            }
        }
        return results.toList()
    }

    /** `false` = la fuente no tiene NINGÚN canal indexado (guía vacía, sin descargar o fallida):
     *  no puede dar programas ni resolver canales. */
    suspend fun hasIndexedChannels(sourceId: Long): Boolean = epgChannelDao.countBySource(sourceId) > 0

    /**
     * Icono de uno o varios canales EPG ya resueltos (sourceId/channelId conocidos) — para
     * cuando la resolución vino de [EpgChannelResolutionStore] en vez de [resolveChannel]/
     * [resolveChannels], que ya lo traen incluido. No hace matching, es una consulta directa.
     */
    suspend fun channelIconUrls(sourceId: Long, channelIds: List<String>): Map<String, String?> {
        if (channelIds.isEmpty()) return emptyMap()
        return lookupChannels(sourceId, channelIds.distinct()).mapValues { it.value.iconUrl }
    }

    /** Todos los programas retenidos del canal, ordenados por inicio — igual forma que `ChannelEpg.programs`. */
    suspend fun allPrograms(resolved: ResolvedChannel): List<TvProgram> =
        epgProgrammeDao.getAllForChannel(resolved.sourceId, resolved.channelId).map { it.toTvProgram() }

    /** Ventana de lista (ayer → pasado mañana). Ver [listWindowBounds]. */
    suspend fun upcomingPrograms(
        resolved: ResolvedChannel,
        nowMs: Long = System.currentTimeMillis()
    ): List<TvProgram> {
        val (windowStart, windowEnd) = listWindowBounds(nowMs)
        return epgProgrammeDao.getInWindowForChannel(
            sourceId = resolved.sourceId,
            channelId = resolved.channelId,
            windowStartMs = windowStart,
            windowEndMs = windowEnd
        ).map { it.toTvProgram() }
    }

    suspend fun upcomingProgramsForChannels(
        sourceId: Long,
        channelIds: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, List<TvProgram>> {
        if (channelIds.isEmpty()) return emptyMap()
        val (windowStart, windowEnd) = listWindowBounds(nowMs)
        val grouped = LinkedHashMap<String, MutableList<TvProgram>>()
        // DIAGNÓSTICO TEMPORAL (auditoría "Player -> IZQUIERDA -> guía", quitar tras confirmar la
        // causa): programmeQuery ya se midió como el cuello de botella (800ms-1.7s por lote de
        // ~15 canales, con onDemandMatching=0 -- no es el matching). Mismo tag que el resto
        // (EpgMetrics.log -> "Trama:EpgMetrics") para que aparezca con el mismo filtro de logcat.
        // rowsReturned vs sourceTotalRows distingue "hay muchísimos datos de verdad" de "el plan
        // de consulta no está aprovechando el índice esperado" para el mismo volumen.
        val queryStart = EpgMetrics.now()
        var rowsReturned = 0
        channelIds.distinct().chunked(ROOM_IN_CHUNK).forEach { chunk ->
            val rows = epgProgrammeDao.getInWindowForChannels(
                sourceId = sourceId,
                channelIds = chunk,
                windowStartMs = windowStart,
                windowEndMs = windowEnd,
                maxProgramDurationMs = MAX_PROGRAM_DURATION_MS
            )
            rowsReturned += rows.size
            rows.forEach { entity ->
                grouped.getOrPut(entity.channelId) { mutableListOf() }.add(entity.toTvProgram())
            }
        }
        EpgMetrics.log(
            "GUIDE_TIMING", EpgMetrics.elapsedMs(queryStart),
            "phase" to "programmeQueryDetail", "source" to sourceId, "channels" to channelIds.size,
            "rowsReturned" to rowsReturned, "sourceTotalRows" to epgProgrammeDao.countBySource(sourceId)
        )
        // DIAGNÓSTICO TEMPORAL: plan de ejecución real de SQLite para el mismo WHERE/ORDER BY --
        // confirma si usa el índice ("sourceId","channelId","startTime") o escanea la tabla.
        // @RawQuery porque Room no valida sentencias EXPLAIN en tiempo de compilación -- la
        // query se arma a mano con los mismos placeholders que generaría @Query para IN (:list).
        runCatching {
            val distinctIds = channelIds.distinct()
            val placeholders = distinctIds.joinToString(",") { "?" }
            val sql = """
                EXPLAIN QUERY PLAN
                SELECT * FROM epg_programmes
                WHERE sourceId = ? AND channelId IN ($placeholders)
                AND endTime >= ? AND startTime < ?
                AND startTime >= (? - ?)
                ORDER BY channelId ASC, startTime ASC
            """.trimIndent()
            val args: List<Any> = buildList {
                add(sourceId)
                addAll(distinctIds)
                add(windowStart)
                add(windowEnd)
                add(windowStart)
                add(MAX_PROGRAM_DURATION_MS)
            }
            val argsArray = args.toTypedArray()
            val plan = epgProgrammeDao.explainQueryPlan(SimpleSQLiteQuery(sql, argsArray))
            EpgMetrics.log(
                "GUIDE_TIMING", null,
                "phase" to "programmeQueryPlan", "source" to sourceId,
                "plan" to plan.joinToString(" | ") { it.detail }
            )
        }
        return grouped
    }

    /**
     * Búsqueda de programas por texto — única implementación desde el retiro completo de
     * LEGACY. Compara [normalizedQuery] como
     * subcadena (en cualquier posición) contra el título normalizado del programa, **solo el
     * título**, no descripción ni categoría, para que no aparezcan coincidencias por texto que
     * el usuario no ve como título en los resultados. El filtro y el límite se resuelven en SQL
     * (`EpgProgrammeDao.searchByTitle`, sobre `titleNormalized`, precalculado al insertar) — no
     * en Kotlin: con varios millones de registros EPG retenidos, traer todos los candidatos a
     * Kotlin antes de filtrar era el cuello de botella real.
     *
     * UNA fuente por llamada y resultados en orden de `endTime` (el del índice), con
     * [limit]/[offset] para pedir por tramos -- ver el porqué medido en
     * [com.trama.trama.data.local.dao.EpgProgrammeDao.searchByTitleInSource]. Devolver menos de
     * [limit] significa que la fuente no tiene más aciertos.
     */
    suspend fun searchProgramsInSource(
        sourceId: Long,
        normalizedQuery: String,
        limit: Int,
        offset: Int = 0,
        minEndTime: Long = System.currentTimeMillis()
    ): List<ProgramSearchHit> {
        if (normalizedQuery.length < SearchTextMatcher.MIN_QUERY_LENGTH || limit <= 0 || offset < 0) {
            return emptyList()
        }

        return epgProgrammeDao.searchByTitleInSource(sourceId, minEndTime, normalizedQuery, limit, offset).map { row ->
            ProgramSearchHit(
                sourceId = row.sourceId,
                channelId = row.channelId,
                channelName = row.channelName,
                channelIconUrl = row.channelIconUrl,
                program = TvProgram(
                    name = row.title,
                    description = row.description,
                    startTime = row.startTime,
                    endTime = row.endTime,
                    category = row.category
                )
            )
        }
    }

    private suspend fun resolveChannelId(sourceId: Long, item: AnalyzedItem): String? {
        for (key in EpgChannelMatcher.roomAliasKeys(item)) {
            epgAliasDao.findChannelId(sourceId, key)?.let { return it }
        }
        return null
    }

    private suspend fun lookupAliases(sourceId: Long, aliases: List<String>): Map<String, String> {
        if (aliases.isEmpty()) return emptyMap()
        val hits = LinkedHashMap<String, String>()
        aliases.chunked(ROOM_IN_CHUNK).forEach { chunk ->
            epgAliasDao.findChannelIds(sourceId, chunk).forEach { row ->
                hits.putIfAbsent(row.aliasNormalized, row.channelId)
            }
        }
        return hits
    }

    private suspend fun lookupChannels(
        sourceId: Long,
        channelIds: List<String>
    ): Map<String, EpgChannelEntity> {
        if (channelIds.isEmpty()) return emptyMap()
        return channelIds.chunked(ROOM_IN_CHUNK).flatMap { chunk ->
            epgChannelDao.getBySourceAndChannels(sourceId, chunk)
        }.associateBy { it.channelId }
    }

    private fun EpgProgrammeEntity.toTvProgram(): TvProgram = TvProgram(
        name = title,
        description = description,
        startTime = startTime,
        endTime = endTime,
        category = category
    )

    companion object {
        /**
         * SQLite limita las variables por sentencia (~999). Deja margen para sourceId y
         * los bordes de ventana que viajan en la misma query.
         */
        private const val ROOM_IN_CHUNK = 400

        /**
         * Trama: límite inferior indexable para [com.trama.trama.data.local.dao.EpgProgrammeDao
         * .getInWindowForChannels] -- ver el diagnóstico medido (banco de pruebas SQLite con el
         * esquema y volumen real de `epg_programmes`) que demostró la causa real de la lentitud
         * de esa consulta: sin este límite, `startTime` en el índice `(sourceId, channelId,
         * startTime)` solo tenía un límite SUPERIOR (`startTime < ventana_fin`) -- el límite
         * inferior real vive en `endTime >= ventana_inicio`, y `endTime` no forma parte de ese
         * índice, así que SQLite recorría cada canal desde su primer programa RETENIDO (semanas o
         * meses de historial con `cacheRetentionHours` alto) hasta el final de la ventana. Medido:
         * de 34-39ms (con 240 días de historial retenido) a 0-1ms añadiendo este límite, sin
         * cambiar ni una fila del resultado.
         *
         * No existe en el proyecto ningún límite de duración de programa ya establecido
         * (comprobado: `XmlTvParser` no valida `stop - start` al ingerir, `EpgProgrammeEntity` no
         * tiene ninguna restricción de duración) -- este es un valor nuevo, deliberadamente
         * generoso para no arriesgar excluir un programa legítimo que empezara antes de la
         * ventana y siguiera emitiéndose dentro de ella: la inmensa mayoría de los programas de
         * TV duran entre 30 minutos y unas pocas horas, e incluso los casos más extremos de
         * calidad de dato reales (retransmisiones deportivas maratonianas, bloques nocturnos que
         * algunos paneles IPTV agrupan como una única entrada XMLTV) rara vez superan las 24h
         * seguidas -- 48h da el doble de margen sobre ese caso extremo más generoso, y sigue
         * siendo minúsculo frente a semanas/meses de historial retenido (sigue eliminando el
         * recorrido de ese historial casi por completo).
         */
        private val MAX_PROGRAM_DURATION_MS = java.util.concurrent.TimeUnit.HOURS.toMillis(48)

        /**
         * Misma ventana que [com.trama.trama.ui.content.TvGuideProgramSchedule.initialVisiblePrograms]
         * (ayer, hoy y mañana): basta para filas de guía/slider (actual + siguiente) sin cargar
         * toda la retención del canal.
         */
        fun listWindowBounds(nowMs: Long = System.currentTimeMillis()): Pair<Long, Long> {
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val start = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
            return start to end
        }
    }
}

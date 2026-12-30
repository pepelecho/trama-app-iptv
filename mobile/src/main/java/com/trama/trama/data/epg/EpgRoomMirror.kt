package com.trama.trama.data.epg

import androidx.room.withTransaction
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.analysis.CatalogTitleNormalizer
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.data.model.epg.XmlTvDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Copia en Room, en segundo plano, lo que el parser XMLTV produce (`XmlTvDocument`). Es el
 * único pipeline de ingesta EPG — desde el retiro completo del sistema antiguo,
 * Room es también la única fuente de lectura, incluida
 * la búsqueda (`EpgRoomEngine.searchPrograms`).
 *
 * Reutiliza `EpgChannelMatcher.buildAliasToChannelId` para el matching de alias, y la misma
 * conversión start/stop → epoch (`XmlTvDateTimeParser` + timeShift) y regla de descarte
 * (`end <= start`) que usaba el sistema antiguo, para no introducir divergencias de datos.
 */
class EpgRoomMirror(
    private val scope: CoroutineScope,
    private val database: TramaDatabase,
    private val epgChannelDao: EpgChannelDao,
    private val epgAliasDao: EpgAliasDao,
    private val epgProgrammeDao: EpgProgrammeDao
) {

    /** Un mutex por fuente: evita que dos copias concurrentes de la misma fuente se entrelacen. */
    private val mirrorMutexes = ConcurrentHashMap<Long, Mutex>()

    /**
     * Dispara la copia en segundo plano; nunca bloquea ni puede alterar al llamador.
     *
     * [retentionCutoffMillis] es el mismo corte que ya calculó [XmlTvParseOptions.forSource]
     * (`options.minEndTimeMillis`): un programa con `endTime` anterior a este corte se purga de
     * Room tras el upsert. `null` (retención desactivada, `cacheRetentionHours <= 0`) desactiva
     * también la purga — se conserva todo, igual que antes.
     *
     * Devuelve el [Job] lanzado — el único llamador de producción ([EpgLoader]) lo ignora (fuego
     * y olvido, como antes), pero permite a los tests esperar de forma determinista con `.join()`
     * en vez de depender de temporización.
     */
    fun mirrorAsync(
        sourceId: Long,
        document: XmlTvDocument,
        timeShiftMinutes: Int,
        retentionCutoffMillis: Long?
    ): Job = scope.launch {
        runCatching { mirror(sourceId, document, timeShiftMinutes, retentionCutoffMillis) }
            .onFailure { error ->
                TramaLog.w(TAG, "Fallo copiando EPG a Room (fuente $sourceId)", error)
            }
    }

    private suspend fun mirror(
        sourceId: Long,
        document: XmlTvDocument,
        timeShiftMinutes: Int,
        retentionCutoffMillis: Long?
    ) {
        val mutex = mirrorMutexes.getOrPut(sourceId) { Mutex() }
        mutex.withLock {
            val start = EpgMetrics.now()

            val channelEntities = document.channels.map { channel ->
                EpgChannelEntity(
                    sourceId = sourceId,
                    channelId = channel.id,
                    displayName = channel.displayNames.firstOrNull()?.trim().orEmpty()
                        .ifBlank { channel.id },
                    iconUrl = channel.iconUrls.firstOrNull()
                )
            }

            // Primero en insertarse gana (mismo criterio que el matching de alias original).
            val buildIndexStart = EpgMetrics.now()
            val aliasEntities = EpgChannelMatcher.buildAliasToChannelId(document.channels)
                .map { (alias, channelId) ->
                    EpgAliasEntity(sourceId = sourceId, channelId = channelId, aliasNormalized = alias)
                }
            EpgMetrics.log(
                "EPG_TIMING", EpgMetrics.elapsedMs(buildIndexStart),
                "source" to sourceId, "phase" to "buildIndex", "aliases" to aliasEntities.size
            )

            val programmeEntities = document.programmes.mapNotNull { programme ->
                val startMs = XmlTvDateTimeParser.parseToEpochMillis(programme.start, timeShiftMinutes)
                    ?: return@mapNotNull null
                val endMs = XmlTvDateTimeParser.parseToEpochMillis(programme.stop, timeShiftMinutes)
                    ?: return@mapNotNull null
                if (endMs <= startMs) return@mapNotNull null
                val title = programme.title?.trim().orEmpty().ifBlank { "Sin título" }
                EpgProgrammeEntity(
                    sourceId = sourceId,
                    channelId = programme.channelId,
                    startTime = startMs,
                    endTime = endMs,
                    title = title,
                    description = programme.description?.trim()?.takeIf { it.isNotEmpty() },
                    category = programme.categories.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
                    titleNormalized = CatalogTitleNormalizer.normalize(title)
                )
            }

            database.withTransaction {
                // Canales y alias: reemplazo total (sin historial que conservar aquí).
                epgChannelDao.deleteBySource(sourceId)
                epgAliasDao.deleteBySource(sourceId)
                channelEntities.chunked(BATCH_SIZE).forEach { epgChannelDao.insertAll(it) }
                aliasEntities.chunked(BATCH_SIZE).forEach { epgAliasDao.insertAll(it) }

                // Programas: upsert (sin deleteBySource) — conserva el histórico ya almacenado
                // de refrescos anteriores aunque el XMLTV actual ya no lo incluya; un programa
                // que sí sigue viniendo simplemente se actualiza gracias al índice único
                // (sourceId, channelId, startTime) de EpgProgrammeEntity.
                programmeEntities.chunked(BATCH_SIZE).forEach { epgProgrammeDao.insertAll(it) }
                // Purga solo lo que superó la retención histórica configurada — nunca lo que el
                // proveedor simplemente dejó de enviar en este XMLTV.
                if (retentionCutoffMillis != null) {
                    epgProgrammeDao.deleteExpired(sourceId, retentionCutoffMillis)
                }
            }

            verify(
                sourceId = sourceId,
                parsedChannels = document.channels.size,
                parsedProgrammes = document.programmes.size,
                parsedAliases = aliasEntities.size,
                durationMs = EpgMetrics.elapsedMs(start)
            )
        }
    }

    private suspend fun verify(
        sourceId: Long,
        parsedChannels: Int,
        parsedProgrammes: Int,
        parsedAliases: Int,
        durationMs: Long
    ) {
        val roomChannels = epgChannelDao.countBySource(sourceId)
        val roomAliases = epgAliasDao.countBySource(sourceId)
        val roomProgrammes = epgProgrammeDao.countBySource(sourceId)

        // Canales/alias siguen siendo reemplazo total: deben coincidir exactamente. Programas
        // ya no — con retención histórica, Room conserva de refrescos anteriores lo que el
        // XMLTV actual puede no traer, así que roomProgrammes >= parsedProgrammes es el
        // resultado esperado, no una discrepancia (sí lo sería que fuera MENOR: indicaría un
        // fallo de inserción).
        val matches = roomChannels == parsedChannels &&
            roomProgrammes >= parsedProgrammes &&
            roomAliases == parsedAliases

        EpgMetrics.log(
            "roomMirror", durationMs,
            "phase" to "roomMirror",
            "source" to sourceId,
            "parsedChannels" to parsedChannels, "roomChannels" to roomChannels,
            "parsedProgrammes" to parsedProgrammes, "roomProgrammes" to roomProgrammes,
            "parsedAliases" to parsedAliases, "roomAliases" to roomAliases,
            "match" to matches
        )
        if (!matches) {
            TramaLog.w(
                TAG,
                "Discrepancia Room vs sistema antiguo en fuente $sourceId: " +
                    "canales $roomChannels/$parsedChannels, " +
                    "programas $roomProgrammes/$parsedProgrammes, " +
                    "alias $roomAliases/$parsedAliases"
            )
        }
    }

    companion object {
        private const val TAG = "EpgRoomMirror"
        private const val BATCH_SIZE = 500
    }
}

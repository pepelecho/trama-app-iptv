package com.trama.trama.data.epg

import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.TimeUnit

/** Canal EPG ya resuelto: la clave con la que se consultan sus programas. */
data class EpgChannelRef(val sourceId: Long, val channelId: String)

/** Primer y último instante con programación almacenada entre un conjunto de fuentes. */
data class EpgAvailableRange(val earliestStartMs: Long, val latestEndMs: Long)

/**
 * Reestructuración de la guía, Etapa 1 (motor de datos): lectura de programación por VENTANA
 * LIBRE `[windowStartMs, windowEndMs)` sobre Room, sin ningún concepto de "día" -- la ventana
 * la decide quien llama (el controlador de tiempo de la guía nueva, Etapa 2) y puede estar en
 * cualquier punto del pasado o del futuro que tenga datos.
 *
 * Para la guía nueva sustituye a `EpgRoomEngine.upcomingProgramsForChannels` +
 * `listWindowBounds` (ventana fija ayer→pasado mañana), que siguen intactos para los
 * consumidores actuales. Reutiliza la MISMA consulta indexada
 * (`EpgProgrammeDao.getInWindowForChannels`, con su límite inferior `startTime >= inicio -
 * 48 h`) y el mismo troceo de `IN (...)`. No conoce playlists, canales IPTV ni resolución:
 * recibe refs ya resueltas. Sin consumidores de producción hasta la Etapa 2.
 */
class EpgWindowEngine(
    private val epgProgrammeDao: EpgProgrammeDao,
    private val dataVersion: EpgDataVersion
) {

    /** Ver [EpgDataVersion]: "los programas cambiaron, vuelve a consultar tu ventana". */
    val version: StateFlow<Long> get() = dataVersion.version

    /**
     * Programas de [refs] que solapan con la ventana, agrupados por ref y ordenados por inicio.
     * Las refs sin programación no aparecen en el mapa (el llamador decide si eso es "sin
     * información" o "cargando"). Una consulta por fuente y trozo de [ROOM_IN_CHUNK] canales.
     */
    suspend fun programsFor(
        refs: Collection<EpgChannelRef>,
        windowStartMs: Long,
        windowEndMs: Long
    ): Map<EpgChannelRef, List<TvProgram>> {
        if (refs.isEmpty() || windowEndMs <= windowStartMs) return emptyMap()
        val result = HashMap<EpgChannelRef, MutableList<TvProgram>>()
        refs.groupBy { it.sourceId }.forEach { (sourceId, sourceRefs) ->
            sourceRefs.map { it.channelId }.distinct().chunked(ROOM_IN_CHUNK).forEach { chunk ->
                val rows = epgProgrammeDao.getInWindowForChannels(
                    sourceId = sourceId,
                    channelIds = chunk,
                    windowStartMs = windowStartMs,
                    windowEndMs = windowEndMs,
                    maxProgramDurationMs = MAX_PROGRAM_DURATION_MS
                )
                rows.forEach { row ->
                    result.getOrPut(EpgChannelRef(sourceId, row.channelId)) { mutableListOf() } += row.toTvProgram()
                }
            }
        }
        return result
    }

    /**
     * Límites REALES de la programación almacenada para [sourceIds]: el único tope legítimo de
     * la navegación temporal (no hay "hoy + X días"). `null` si no hay datos.
     */
    suspend fun availableRange(sourceIds: Collection<Long>): EpgAvailableRange? {
        if (sourceIds.isEmpty()) return null
        val ids = sourceIds.distinct()
        val earliest = epgProgrammeDao.minStartTime(ids) ?: return null
        val latest = epgProgrammeDao.maxEndTime(ids) ?: return null
        if (latest <= earliest) return null
        return EpgAvailableRange(earliestStartMs = earliest, latestEndMs = latest)
    }

    private fun EpgProgrammeEntity.toTvProgram(): TvProgram = TvProgram(
        name = title,
        description = description,
        startTime = startTime,
        endTime = endTime,
        category = category
    )

    companion object {
        /** Margen bajo el límite de ~999 variables ligadas de SQLite (mismo criterio que EpgRoomEngine). */
        const val ROOM_IN_CHUNK = 400

        /** Ver el razonamiento medido en `EpgRoomEngine.MAX_PROGRAM_DURATION_MS`: límite inferior indexable. */
        val MAX_PROGRAM_DURATION_MS: Long = TimeUnit.HOURS.toMillis(48)
    }
}

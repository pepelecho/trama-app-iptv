package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.ui.androidtv.epg.model.EpgChannelItem
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange

/**
 * Guía EPG canvas, Fase 3: instantánea INMUTABLE de lo que la guía puede pintar. Cada
 * actualización produce una instantánea nueva que comparte las listas de las filas que no
 * cambiaron (no se copia nada por fila). El Canvas y el navegador solo ven esto.
 *
 * - [sessionId] cambia solo al reiniciar la sesión (categoría/catálogo): entonces las filas pueden
 *   ser otras. Dentro de una sesión las filas son append-only: el índice N siempre es el mismo canal.
 * - [timelineOriginMs] es fijo por sesión.
 * - [coverage] son los límites REALES de la programación almacenada (o la cobertura de reserva
 *   mientras no hay datos), que acotan el scroll; NO es lo que está cargado.
 */
class EpgGuideSnapshot(
    val sessionId: Long,
    override val timelineOriginMs: Long,
    override val coverage: EpgTimeRange,
    val channels: List<EpgChannelItem>,
    private val programs: List<List<EpgProgramItem>>,
    val dataVersion: Long,
    val hasMoreChannels: Boolean
) : EpgGuideData {

    init {
        require(programs.size == channels.size) { "programas (${programs.size}) ≠ canales (${channels.size})" }
    }

    override val rowCount: Int get() = channels.size
    override fun channelAt(index: Int): EpgChannelItem = channels[index]
    override fun programsAt(index: Int): List<EpgProgramItem> = programs[index]

    /** Índice de la fila de un canal por identidad, o -1. */
    fun rowIndexOf(channelId: String): Int = channels.indexOfFirst { it.id == channelId }

    companion object {
        fun empty(sessionId: Long, originMs: Long, coverage: EpgTimeRange, version: Long) =
            EpgGuideSnapshot(sessionId, originMs, coverage, emptyList(), emptyList(), version, hasMoreChannels = false)
    }
}

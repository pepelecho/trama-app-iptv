package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.flow.StateFlow

/**
 * Guía EPG canvas, Fase 3: PUERTOS de lectura de la sesión. La capa de datos existente (Room v20,
 * staging, swap atómico, `EpgDataVersion`, `EpgWindowEngine`, paginación keyset) es la fuente de
 * verdad; estos puertos solo la exponen a la sesión de la guía. Los adaptadores reales viven en
 * `data/real`; los tests usan fakes.
 */

/** Canal tal y como lo entrega la lista (no la EPG). [id] es la clave compuesta estable de Trama. */
data class EpgSourceChannel(
    val id: String,
    val name: String,
    val logoUrl: String?,
    val playlistId: Long,
    val item: AnalyzedItem
)

/** Página keyset de canales. [nextCursor] es opaco: se devuelve tal cual en la siguiente llamada. */
data class EpgSourceChannelPage(
    val channels: List<EpgSourceChannel>,
    val nextCursor: Any?,
    val hasMore: Boolean
)

interface EpgChannelSource {
    /** Prepara la estructura (categorías/listas) si hace falta; idempotente. */
    suspend fun prepare()

    suspend fun loadPage(categoryId: String, cursor: Any?, limit: Int): EpgSourceChannelPage
}

interface EpgRefSource {
    /** Ref EPG `(sourceId, channelId)` de cada ítem, o null si no resuelve. Mismo orden que [items]. */
    suspend fun resolve(playlistId: Long, items: List<AnalyzedItem>): List<EpgChannelRef?>

    /** Desfase configurado por el usuario para ese canal (se suma a los tiempos de sus programas). */
    fun offsetMs(playlistId: Long, item: AnalyzedItem): Long
}

interface EpgProgramSource {
    suspend fun programsFor(refs: Collection<EpgChannelRef>, windowStartMs: Long, windowEndMs: Long): Map<EpgChannelRef, List<TvProgram>>

    suspend fun availableRange(sourceIds: Collection<Long>): EpgAvailableRange?

    /** `EpgDataVersion`: cada valor nuevo = "los programas cambiaron" tras un swap atómico. */
    val version: StateFlow<Long>
}

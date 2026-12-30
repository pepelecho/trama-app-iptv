package com.trama.trama.data.epg

import com.trama.trama.data.local.dao.EpgChannelResolutionDao
import com.trama.trama.data.local.entities.EpgChannelResolutionEntity
import com.trama.trama.data.local.dao.PlaylistRevisionRow

/**
 * Envoltorio del DAO de resoluciones persistidas canal Trama -> canal EPG (ver
 * [TvEpgService] para dónde se usa). Solo sabe leer/escribir filas y decidir si una fila
 * sigue siendo válida — no conoce el algoritmo de matching ni las fuentes EPG.
 */
class EpgChannelResolutionStore(
    private val dao: EpgChannelResolutionDao
) {

    sealed class Lookup {
        data class Hit(val resolved: EpgRoomEngine.ResolvedChannel) : Lookup()
        object NegativeHit : Lookup()
        /** No hay fila para este channelKey todavía. */
        object Miss : Lookup()
        /** Hay fila, pero indexRevision o matchInputKey ya no coinciden -- hay que recalcular. */
        object Stale : Lookup()
    }

    /**
     * [matchInputKeyByChannelKey] debe traer una entrada por cada elemento de [channelKeys]. Se
     * consulta Room en lotes de [CHUNK_SIZE] (mismo límite que [EpgRoomEngine.ROOM_IN_CHUNK]).
     */
    suspend fun getBatch(
        channelKeys: List<String>,
        matchInputKeyByChannelKey: Map<String, String>,
        currentRevision: Long
    ): Map<String, Lookup> {
        if (channelKeys.isEmpty()) return emptyMap()
        val distinctKeys = channelKeys.distinct()
        val rows = distinctKeys.chunked(CHUNK_SIZE)
            .flatMap { dao.getByChannelKeys(it) }
            .associateBy { it.channelKey }

        return distinctKeys.associateWith { key ->
            val row = rows[key] ?: return@associateWith Lookup.Miss
            val expectedMatchInput = matchInputKeyByChannelKey[key]
            if (row.indexRevision != currentRevision || row.matchInputKey != expectedMatchInput) {
                Lookup.Stale
            } else if (row.epgSourceId != null && row.epgChannelId != null) {
                Lookup.Hit(
                    EpgRoomEngine.ResolvedChannel(
                        sourceId = row.epgSourceId,
                        channelId = row.epgChannelId,
                        iconUrl = null // el store no conoce iconUrl -- lo rellena el llamador
                    )
                )
            } else {
                Lookup.NegativeHit
            }
        }
    }

    suspend fun get(channelKey: String, matchInputKey: String, currentRevision: Long): Lookup =
        getBatch(listOf(channelKey), mapOf(channelKey to matchInputKey), currentRevision)[channelKey]
            ?: Lookup.Miss

    /** [resolutions] puede incluir resoluciones negativas (epgSourceId/epgChannelId null). */
    suspend fun saveBatch(resolutions: List<EpgChannelResolutionEntity>) {
        if (resolutions.isEmpty()) return
        resolutions.chunked(CHUNK_SIZE).forEach { dao.upsertAll(it) }
    }

    suspend fun deleteByPlaylist(playlistId: Long) {
        dao.deleteByPlaylist(playlistId)
    }

    /** Ver [EpgChannelResolutionDao.getMaxRevisionByPlaylist]. */
    suspend fun maxRevisionByPlaylist(): List<PlaylistRevisionRow> = dao.getMaxRevisionByPlaylist()

    companion object {
        private const val CHUNK_SIZE = 400
    }
}

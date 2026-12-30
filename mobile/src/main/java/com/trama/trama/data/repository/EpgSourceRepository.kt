package com.trama.trama.data.repository

import com.trama.trama.data.epg.EpgLoader
import com.trama.trama.data.local.dao.EpgSourceDao
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.epg.XmlTvDocument
import kotlinx.coroutines.flow.Flow

class EpgSourceRepository(
    private val epgSourceDao: EpgSourceDao,
    private val epgLoader: EpgLoader,
    /** Habilitar/deshabilitar/reordenar/añadir/quitar una fuente puede cambiar qué fuente gana
     *  el matching aunque no se haya reindexado ningún XMLTV -- avisa para que las resoluciones
     *  EPG persistidas (ver EpgChannelResolutionStore) queden stale igual que con un reindexado
     *  real, en vez de sobrevivir a un cambio de configuración que las puede haber invalidado.
     *  Recibe el playlistId de la fuente afectada: la invalidación es por playlist (ver
     *  TvEpgService.bumpIndexRevision), no global -- cambiar la config de una playlist no debe
     *  invalidar las resoluciones ya resueltas de otra. Suspend porque bumpIndexRevision necesita
     *  poder esperar el arranque perezoso de la revisión persistida (ver
     *  EpgChannelResolver.ensureRevisionsRestored) antes de mintar una nueva. */
    private val onSourcesChanged: suspend (Long) -> Unit = {}
) {

    fun getSourcesFlow(playlistId: Long): Flow<List<EpgSourceEntity>> =
        epgSourceDao.getByPlaylistFlow(playlistId)

    suspend fun getSources(playlistId: Long): List<EpgSourceEntity> =
        epgSourceDao.getByPlaylist(playlistId)

    suspend fun getSourceById(id: Long): EpgSourceEntity? =
        epgSourceDao.getById(id)

    suspend fun insert(source: EpgSourceEntity): Long =
        epgSourceDao.insert(source).also { onSourcesChanged(source.playlistId) }

    suspend fun update(source: EpgSourceEntity) {
        epgSourceDao.update(source)
        onSourcesChanged(source.playlistId)
    }

    suspend fun delete(source: EpgSourceEntity) {
        epgSourceDao.delete(source)
        onSourcesChanged(source.playlistId)
    }

    suspend fun updateAll(sources: List<EpgSourceEntity>) {
        epgSourceDao.updateAll(sources)
        for (playlistId in sources.map { it.playlistId }.distinct()) {
            onSourcesChanged(playlistId)
        }
    }

    suspend fun getNextPosition(playlistId: Long): Int =
        epgSourceDao.countByPlaylist(playlistId)

    suspend fun loadXmlTvDocument(url: String, userAgent: String? = null): XmlTvDocument =
        epgLoader.load(url, userAgent)
}

package com.trama.trama.data.repository

import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.catalog.CatalogIngestionIds
import com.trama.trama.data.catalog.CatalogIngestionSink
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.playlists.PlaylistAnalysisRequest
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import com.trama.trama.data.model.playlists.StoredCategorySelection
import com.trama.trama.data.model.playlists.mergeWithExisting
import com.trama.trama.data.model.playlists.toCategoryGroups
import com.trama.trama.core.util.TramaLog

class PlaylistRefreshService(
    private val playlistRepository: PlaylistRepository
) {

    suspend fun refresh(
        playlist: PlaylistEntity,
        stored: StoredCategorySelection,
        /**
         * Una parte del catálogo de una PRIMERA importación ya está en Room y es visible (o, si la
         * importación falló, se acaba de retirar): quien llama avisa a la interfaz para que recargue.
         */
        onPartialContent: () -> Unit = {},
        onProgress: (Int, String) -> Unit = { _, _ -> }
    ): Result<StoredCategorySelection> {
        // Refresco de una lista que YA tiene catálogo: se escribe bajo un id de staging, no
        // directamente sobre playlist.id: así el catálogo actual sigue intacto y disponible durante
        // todo el refresco (que puede tardar minutos en listas grandes) y solo se sustituye de
        // golpe, al final, si todo ha ido bien (reemplazo
        // sin ventana vacía).
        //
        // PRIMERA importación (lista nueva, o catálogo vacío tras restaurar un backup): no hay nada
        // que proteger, y esconderlo todo en staging hasta el final dejaba la app minutos sin un
        // solo contenido de la lista. Se escribe con el id real y cada tipo de contenido se publica
        // en cuanto termina de descargarse (TV, luego películas, luego series).
        val progressive = playlist.lastUpdate == null || playlistRepository.isPlaylistCacheInaccessible(playlist.id)
        val ingestionId = if (progressive) playlist.id else CatalogIngestionIds.stagingIdFor(playlist.id)
        var ingestionSink: CatalogIngestionSink? = null
        CatalogDebugLog.catalog(
            "refresh playlistId=${playlist.id} mode=${if (progressive) "PROGRESSIVE(first import, real id)" else "STAGING"} " +
                "ingestionId=$ingestionId"
        )
        return try {
            // `lastUpdate == null` es la marca PERSISTENTE de "primera importación sin terminar":
            // mientras dure, el catálogo está a medias y nadie debe fiarse de él (el reconciliador
            // de Mi lista/historial no purga contra él, y si el proceso muere a mitad, el siguiente
            // arranque la repite: ver PlaylistUpdateCoordinator.runDueUpdates).
            if (progressive && playlist.lastUpdate != null) {
                playlistRepository.updatePlaylist(playlist.copy(lastUpdate = null))
            }
            val request = PlaylistAnalysisRequest(
                type = playlist.type,
                serverUrl = playlist.serverUrl,
                username = playlist.username,
                password = playlist.password,
                m3uUrl = playlist.m3uUrl,
                userAgent = playlist.userAgent,
                includeTv = playlist.includeTv,
                includeVod = playlist.includeVod
            )
            val output = playlistRepository.analyzePlaylist(
                playlistId = ingestionId,
                request = request,
                onProgress = onProgress,
                onPartialResult = { partial, sink ->
                    if (progressive) {
                        // Todo lo descargado de esta fase a Room, sus categorías (sin ellas la lista
                        // se ignora entera al construir Cine/Series/Guía) y aviso de recarga.
                        val phaseStartedAt = CatalogDebugLog.now()
                        sink.flushPending()
                        val flushMs = CatalogDebugLog.elapsedMs(phaseStartedAt)
                        playlistRepository.persistCategories(playlist.id, partial)
                        CatalogDebugLog.catalog(
                            "PHASE PUBLISH playlistId=${playlist.id} flushMs=$flushMs " +
                                "totalMs=${CatalogDebugLog.elapsedMs(phaseStartedAt)} categories(live=${partial.liveCategories.size} " +
                                "vod=${partial.vodCategories.size} series=${partial.seriesCategories.size})"
                        )
                        TramaLog.d(TAG, "Primera importación de la playlist ${playlist.id}: fase publicada, sigue la descarga")
                        onPartialContent()
                    }
                }
            )
            ingestionSink = output.ingestionSink
            val groups = output.result.toCategoryGroups(playlist.includeTv, playlist.includeVod)
            val merged = groups.mergeWithExisting(stored)
            val encoded = SelectedCategoriesCodec.encode(merged)

            val adoptStartedAt = CatalogDebugLog.now()
            playlistRepository.adoptContentCache(playlist.id, ingestionId, output.result, output.ingestionSink)
            CatalogDebugLog.catalog(
                "adoptContentCache done playlistId=${playlist.id} durationMs=${CatalogDebugLog.elapsedMs(adoptStartedAt)} " +
                    "(sink finish + promotion + categories)"
            )
            playlistRepository.updatePlaylist(
                playlist.copy(
                    selectedCategories = encoded,
                    lastUpdate = System.currentTimeMillis(),
                    epgUrl = null
                )
            )
            CatalogDebugLog.catalog("playlist lastUpdate set playlistId=${playlist.id}")
            Result.success(merged)
        } catch (e: Exception) {
            TramaLog.e(TAG, "Error al actualizar playlist ${playlist.id}", e)
            // Si el fallo ocurrió entre un análisis ya terminado y adoptContentCache (que es
            // quien normalmente llama a finish()), el escritor en segundo plano del sink puede
            // seguir vivo esperando más elementos que nunca van a llegar — hay que abortarlo aquí.
            ingestionSink?.cancel()
            runCatching { playlistRepository.discardStagedIngestion(ingestionId) }
            if (progressive) {
                // Lo publicado a medias se retira también de la interfaz: un catálogo incompleto no
                // es fiable (sin índice de búsqueda, sin el resto de tipos). Queda como estaba antes
                // de empezar —sin catálogo— y se reintentará.
                runCatching { playlistRepository.clearCategoriesFor(listOf(playlist.id)) }
                onPartialContent()
            }
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "PlaylistRefreshService"
    }
}

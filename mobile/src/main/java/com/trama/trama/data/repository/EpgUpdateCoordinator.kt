package com.trama.trama.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class EpgUpdateCoordinator(
    private val playlistRepository: PlaylistRepository,
    private val tvEpgService: TvEpgService
) {

    /**
     * [onAppLaunch] `true` solo desde las Activities raíz al abrir la app; el worker periódico lo
     * deja en `false`. Decide si tocan las fuentes con "Actualizar al abrir la app".
     */
    suspend fun runDueUpdates(onAppLaunch: Boolean = false): Boolean = coroutineScope {
        val playlists = playlistRepository.getEnabledPlaylists().filter { it.includeTv }
        if (playlists.isEmpty()) return@coroutineScope false

        val results = playlists.map { playlist ->
            async {
                tvEpgService.refreshDueSources(playlist.id, playlist.userAgent, onAppLaunch)
            }
        }.awaitAll()

        results.any { refreshed -> refreshed }
    }
}

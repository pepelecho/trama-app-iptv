package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.data.catalog.CatalogIngestionIds
import kotlinx.coroutines.CancellationException

/**
 * Limpieza pesada tras eliminar una playlist: borra su catálogo (channels/movies/series/episodes,
 * potencialmente cientos de miles de filas), resincroniza los índices FTS y limpia su caché de
 * detalle persistida — todo después de que la fila `playlists` ya haya desaparecido y el usuario
 * ya haya visto la lista desaparecer (eliminación en dos
 * tiempos). Vía WorkManager para sobrevivir al cierre de pantalla y a la recreación del proceso,
 * igual que [PlaylistImportWorker].
 */
class PlaylistCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val playlistId = inputData.getLong(KEY_PLAYLIST_ID, 0L)
        if (playlistId == 0L) return Result.failure()

        val container = TramaApplication.from(applicationContext).container
        return try {
            container.catalogIngestionService.deleteCatalogAndRebuildIndex(playlistId)
            // Red de seguridad: si la playlist se borró mientras se reanalizaba, puede haber
            // filas de staging a medio escribir bajo el id negativo — sin FTS que resincronizar
            // todavía (finish() nunca llegó a ejecutarse para ellas).
            container.catalogIngestionService.clearPlaylistCatalog(CatalogIngestionIds.stagingIdFor(playlistId))
            container.catalogDetailRepository.clearPersistedCache(playlistId)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_PLAYLIST_ID = "playlistId"
    }
}

package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.data.model.playlists.SelectedCategoriesCodec
import kotlinx.coroutines.CancellationException

/**
 * Ejecuta el análisis + importación incremental de una playlist (alta nueva o reanálisis desde el
 * asistente) como trabajo de WorkManager: sobrevive al cierre del asistente y a la recreación del
 * proceso, y reintenta con el backoff estándar si falla
 * (toda la importación en segundo plano). El trabajo real lo hace [PlaylistRefreshJobStore],
 * la misma infraestructura que ya usaba el refresco periódico — este worker es solo el disparador
 * que la hace sobrevivir a la muerte del proceso.
 */
class PlaylistImportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val playlistId = inputData.getLong(KEY_PLAYLIST_ID, -1L)
        if (playlistId <= 0L) return Result.failure()

        val container = TramaApplication.from(applicationContext).container
        val playlist = container.playlistRepository.getPlaylistById(playlistId)
            ?: return Result.failure()

        val stored = SelectedCategoriesCodec.decode(playlist.selectedCategories)
        val success = try {
            // El primer intento es la pulsación del usuario; los reintentos de WorkManager tras un
            // fallo (minutos u horas después, solos) son trabajo en segundo plano: sin aviso.
            container.playlistUpdateCoordinator.runSingleImport(
                playlist,
                stored,
                userVisible = runAttemptCount == 0
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

        return if (success) Result.success() else Result.retry()
    }

    companion object {
        const val KEY_PLAYLIST_ID = "playlistId"
    }
}

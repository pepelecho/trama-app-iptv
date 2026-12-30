package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.data.repository.PlaylistUpdateCoordinator
import com.trama.trama.player.ActivePlaybackRegistry

class PlaylistUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (ActivePlaybackRegistry.shouldDeferPeriodicWork(
                ActivePlaybackRegistry.PERIODIC_PLAYLISTS,
                ActivePlaybackRegistry.MAX_CATALOG_DEFERRALS
            )
        ) return Result.success()
        return runCatching {
            val container = TramaApplication.from(applicationContext).container
            container.playlistUpdateCoordinator.runDueUpdates(PlaylistUpdateCoordinator.Trigger.PERIODIC)
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }
}

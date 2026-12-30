package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.player.ActivePlaybackRegistry

class EpgUpdateWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (ActivePlaybackRegistry.shouldDeferPeriodicWork(
                ActivePlaybackRegistry.PERIODIC_EPG,
                ActivePlaybackRegistry.MAX_CATALOG_DEFERRALS
            )
        ) return Result.success()
        return runCatching {
            TramaApplication.from(applicationContext)
                .container
                .epgUpdateCoordinator
                .runDueUpdates()
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }
}

package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.player.ActivePlaybackRegistry

/**
 * Despierta periódicamente (vía [SportsUpdateScheduler]) para comprobar si hay eventos
 * deportivos nuevos y programar sus recordatorios automáticamente, sin depender de que la
 * app esté abierta. [com.trama.trama.data.repository.SportsRepository.refreshEventsIfStale]
 * ya comprueba internamente si el caché está caducado (no hace red si no hace falta), y ya
 * dispara [com.trama.trama.reminders.FeaturedSportsReminderSynchronizer] cuando llegan
 * eventos nuevos, a través del listener ya conectado en `AppContainer`.
 */
class SportsUpdateWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (ActivePlaybackRegistry.shouldDeferPeriodicWork(
                ActivePlaybackRegistry.PERIODIC_SPORTS,
                ActivePlaybackRegistry.MAX_SPORTS_DEFERRALS
            )
        ) return Result.success()
        return runCatching {
            TramaApplication.from(applicationContext)
                .container
                .sportsRepository
                .refreshEventsIfStale()
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }
}

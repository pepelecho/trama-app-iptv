package com.trama.trama.data.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

/**
 * Igual patrón que [EpgUpdateScheduler]/[PlaylistUpdateScheduler]: WorkManager despierta la
 * app periódicamente para comprobar eventos deportivos nuevos, sin servicio permanente ni
 * temporizador continuo. La cadencia horaria no es agresiva: refreshEventsIfStale() ya evita
 * red si el caché en caché sigue vigente.
 */
object SportsUpdateScheduler {

    private const val WORK_NAME = "sports_periodic_update"

    // Ver PlaylistUpdateScheduler.STARTUP_DELAY_SECONDS: mismo motivo, deja pasar el arranque en
    // frío del primer canal antes de que WorkManager dispare este trabajo.
    private const val STARTUP_DELAY_SECONDS = 20L

    fun ensureScheduled(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<SportsUpdateWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInitialDelay(STARTUP_DELAY_SECONDS, TimeUnit.SECONDS)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}

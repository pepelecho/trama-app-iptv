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

object PlaylistUpdateScheduler {

    private const val WORK_NAME = "playlist_periodic_update"

    // Deja pasar el arranque en frío del primer canal (auth+categorías Xtream compiten por
    // red/CPU/GC justo con setMedia()+decoder init) antes de que WorkManager dispare este
    // trabajo. Mismo criterio que SCHEDULED_UPDATES_STARTUP_DELAY_MS en TvMainActivity.
    private const val STARTUP_DELAY_SECONDS = 20L

    fun ensureScheduled(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<PlaylistUpdateWorker>(1, TimeUnit.HOURS)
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

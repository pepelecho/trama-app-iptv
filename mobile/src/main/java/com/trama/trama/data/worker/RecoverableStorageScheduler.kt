package com.trama.trama.data.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

/**
 * Programa la pasada periódica del presupuesto de datos recuperables (S3): cada 12 h, solo con
 * batería no baja. Idempotente (`enqueueUniquePeriodicWork` + `KEEP`).
 */
object RecoverableStorageScheduler {

    private const val WORK_NAME = "recoverable_storage_maintenance"

    // Ver PlaylistUpdateScheduler.STARTUP_DELAY_SECONDS: mismo motivo, deja pasar el arranque en
    // frío del primer canal antes de que WorkManager dispare este trabajo.
    private const val STARTUP_DELAY_SECONDS = 20L

    fun ensureScheduled(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<RecoverableStorageWorker>(12, TimeUnit.HOURS)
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

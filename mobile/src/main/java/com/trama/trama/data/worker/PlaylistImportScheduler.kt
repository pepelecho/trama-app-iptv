package com.trama.trama.data.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

/** Encola/cancela la importación en segundo plano de una playlist concreta ([PlaylistImportWorker]). */
object PlaylistImportScheduler {

    private fun workName(playlistId: Long) = "playlist_import_$playlistId"

    fun enqueue(context: Context, playlistId: Long) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<PlaylistImportWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putLong(PlaylistImportWorker.KEY_PLAYLIST_ID, playlistId).build())
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .build()

        // KEEP: si ya hay una importación en curso para este id (p. ej. el asistente se reabrió
        // y volvió a pedirla), no se duplica ni se reinicia.
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            workName(playlistId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context, playlistId: Long) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(playlistId))
    }
}

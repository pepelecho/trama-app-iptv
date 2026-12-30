package com.trama.trama.data.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

/** Encola la limpieza pesada en segundo plano de una playlist ya eliminada ([PlaylistCleanupWorker]). */
object PlaylistCleanupScheduler {

    private fun workName(playlistId: Long) = "playlist_cleanup_$playlistId"

    /** Sin restricción de red: es limpieza puramente local (Room + caché en disco). */
    fun enqueue(context: Context, playlistId: Long) {
        val request = OneTimeWorkRequestBuilder<PlaylistCleanupWorker>()
            .setInputData(Data.Builder().putLong(PlaylistCleanupWorker.KEY_PLAYLIST_ID, playlistId).build())
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            workName(playlistId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }
}

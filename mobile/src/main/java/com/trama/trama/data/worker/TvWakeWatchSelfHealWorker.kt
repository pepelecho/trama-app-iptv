package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication
import com.trama.trama.tv.TvWakeWatchService

/** Ver [TvWakeWatchScheduler]. */
class TvWakeWatchSelfHealWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = TramaApplication.from(applicationContext).container.tvDevicePrefs
        if (prefs.openAfterWake) {
            TvWakeWatchService.start(applicationContext)
        } else {
            TvWakeWatchScheduler.cancel(applicationContext)
        }
        return Result.success()
    }
}

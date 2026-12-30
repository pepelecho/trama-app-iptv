package com.trama.trama.data.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Autocuración de `TvWakeWatchService` (ver ese fichero): el servicio puede morir sin que nadie
 * lo reinicie (gestor de memoria del fabricante, Doze) hasta el próximo `BOOT_COMPLETED` real --
 * en un televisor que solo hace standby al "apagar" eso puede tardar semanas. Este worker
 * comprueba periódicamente si `TvDevicePrefs.openAfterWake` sigue activo y, si lo está, reinicia
 * el servicio (`TvWakeWatchService.start` es idempotente: si ya está vivo no hace nada nuevo).
 */
object TvWakeWatchScheduler {

    private const val WORK_NAME = "tv_wake_watch_self_heal"

    /** 15 minutos es el mínimo que permite `PeriodicWorkRequest`. */
    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<TvWakeWatchSelfHealWorker>(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }
}

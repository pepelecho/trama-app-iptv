package com.trama.trama.data.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.trama.trama.TramaApplication

/**
 * Pasada periódica (12 h) del presupuesto de datos recuperables (S3).
 *
 * - Idempotente: [com.trama.trama.data.local.cache.CacheManager.runMaintenanceNow] mide y evacúa
 *   hasta el objetivo; repetirla no hace daño.
 * - No bloquea el Main Thread: `CoroutineWorker` + trabajo de disco en su propio hilo.
 * - Si algo falla o hay una operación sensible activa (gate), devuelve `retry()` y la app sigue
 *   funcionando con normalidad.
 */
class RecoverableStorageWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = runCatching {
        TramaApplication.from(applicationContext)
            .container
            .cacheManager
            .runMaintenanceNow()
    }.fold(
        onSuccess = { result -> if (result.blockedBySensitiveOp) Result.retry() else Result.success() },
        onFailure = { Result.retry() }
    )
}

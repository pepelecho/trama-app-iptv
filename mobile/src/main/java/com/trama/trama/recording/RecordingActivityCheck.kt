package com.trama.trama.recording

import android.app.ActivityManager
import android.content.Context
import com.trama.trama.data.repository.RecordingRepository

/**
 * Detección compartida de "hay una grabación activa ahora mismo".
 *
 * La usan tanto [RecordingCacheCleanup] (S1) como el gate de evicción de
 * [com.trama.trama.data.local.cache.CacheManager] (S3), para no duplicar la lógica.
 *
 * Se considera activa si hay una fila en estado `RECORDING` **o** si `RecordingService` está en
 * ejecución. Para que el chequeo de la fila sea fiable tras un crash, conviene llamarlo después
 * de [RecordingRecovery.recoverInterrupted].
 */
internal object RecordingActivityCheck {

    suspend fun isRecordingActive(
        context: Context,
        recordingRepository: RecordingRepository
    ): Boolean {
        val inProgress = runCatching { recordingRepository.getInProgressRecordings() }
            .getOrDefault(emptyList())
        if (inProgress.isNotEmpty()) return true

        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            @Suppress("DEPRECATION") // en API >= 26 getRunningServices() sigue devolviendo los PROPIOS
            am?.getRunningServices(Int.MAX_VALUE)
                ?.any { it.service.className == RecordingService::class.java.name } == true
        }.getOrDefault(false)
    }
}

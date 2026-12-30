package com.trama.trama.recording

import android.content.Context
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.repository.RecordingRepository

object RecordingRecovery {

    private const val TAG = "RecordingRecovery"

    suspend fun recoverInterrupted(
        context: Context,
        recordingRepository: RecordingRepository,
        configRepository: ConfigRepository,
        storageManager: RecordingStorageManager,
        playbackResolver: RecordingPlaybackResolver,
        smbClient: RecordingSmbClient
    ) {
        val config = configRepository.currentConfig()
        val interrupted = recordingRepository.getInProgressRecordings()
        if (interrupted.isEmpty()) return

        TramaLog.d(TAG, "Recuperando ${interrupted.size} grabación(es) interrumpida(s)")
        interrupted.forEach { entity ->
            recoverEntity(context, recordingRepository, config, storageManager, playbackResolver, smbClient, entity)
        }
    }

    private suspend fun recoverEntity(
        context: Context,
        recordingRepository: RecordingRepository,
        config: AppConfig,
        storageManager: RecordingStorageManager,
        playbackResolver: RecordingPlaybackResolver,
        smbClient: RecordingSmbClient,
        entity: ScheduledRecordingEntity
    ) {
        val hasBytes = RecordingOutputVerifier.hasBytes(
            context = context,
            config = config,
            storageManager = storageManager,
            playbackResolver = playbackResolver,
            smbClient = smbClient,
            entity = entity
        )
        val endedAt = System.currentTimeMillis()
        val updated = if (hasBytes) {
            TramaLog.d(TAG, "Grabación id=${entity.id} recuperada con datos parciales")
            val withStatus = entity.copy(
                status = RecordingJobStatus.COMPLETED,
                programEndTime = endedAt
            )
            val recordedDurationMinutes = RecordingDurationProbe.probeFileDurationMinutes(
                context,
                playbackResolver,
                withStatus
            )
            withStatus.copy(recordedDurationMinutes = recordedDurationMinutes)
        } else {
            TramaLog.d(TAG, "Grabación id=${entity.id} sin datos, marcada como fallida")
            entity.copy(status = RecordingJobStatus.FAILED)
        }
        recordingRepository.update(updated)
    }
}

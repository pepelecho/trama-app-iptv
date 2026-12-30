package com.trama.trama.recording

import android.content.Context
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.repository.RecordingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class RecordingChannelTarget(
    val channelId: String,
    val channelName: String,
    val streamUrl: String,
    val streamUrlAlternatives: List<String> = emptyList(),
    val userAgent: String? = null,
    val channelLogoUrl: String? = null,
    val programDescription: String? = null,
    val programCategory: String? = null
)

data class ScheduleRecordingRequest(
    val target: RecordingChannelTarget,
    val name: String,
    val startAtEpochMs: Long,
    val durationMinutes: Int,
    val repeatDaysMask: Int = 0,
    val programStartTime: Long? = null,
    val programEndTime: Long? = null
)

class RecordingManager(
    private val appContext: Context,
    private val recordingRepository: RecordingRepository,
    private val configRepository: ConfigRepository,
    private val storageManager: RecordingStorageManager,
    private val scheduler: RecordingScheduler,
    private val playbackResolver: RecordingPlaybackResolver,
    private val outputFactory: RecordingOutputFactory,
    private val backgroundScope: CoroutineScope
) {

    private val durationEnrichmentJobs = ConcurrentHashMap<Long, Job>()

    suspend fun evaluateReady(): RecordingStorageAccessStatus {
        if (!com.trama.trama.core.util.NotificationPermissionHelper.hasPermission(appContext)) {
            return RecordingStorageAccessStatus.NotificationPermissionDenied
        }
        return storageManager.evaluateAccess(configRepository.currentConfig())
    }

    suspend fun scheduleRecording(request: ScheduleRecordingRequest): Result<Long> = withContext(Dispatchers.IO) {
        if (evaluateReady() != RecordingStorageAccessStatus.Ready) {
            return@withContext Result.failure(IllegalStateException("Almacenamiento no listo"))
        }
        if (request.durationMinutes < RecordingScheduleConstraints.MIN_DURATION_MINUTES) {
            return@withContext Result.failure(IllegalStateException("Duración inválida"))
        }

        val programStartTime = request.programStartTime
        if (programStartTime != null) {
            val existing = recordingRepository.findActiveProgramSchedule(
                channelId = request.target.channelId,
                programStartTime = programStartTime
            )
            if (existing != null) {
                if (existing.status == RecordingJobStatus.RECORDING) {
                    return@withContext Result.success(existing.id)
                }
                val updated = existing.copy(
                    name = request.name.trim().ifBlank { request.target.channelName },
                    streamUrl = request.target.streamUrl,
                    streamUrlAlternatives = ScheduledRecordingEntity.encodeAlternatives(
                        request.target.streamUrlAlternatives
                    ),
                    userAgent = request.target.userAgent,
                    startAtEpochMs = request.startAtEpochMs,
                    durationMinutes = request.durationMinutes,
                    repeatDaysMask = request.repeatDaysMask,
                    programEndTime = request.programEndTime,
                    programDescription = request.target.programDescription,
                    programCategory = request.target.programCategory,
                    channelLogoUrl = request.target.channelLogoUrl
                )
                recordingRepository.update(updated)
                startScheduledRecording(updated)
                return@withContext Result.success(existing.id)
            }
        }

        val entity = ScheduledRecordingEntity(
            name = request.name.trim().ifBlank { request.target.channelName },
            channelId = request.target.channelId,
            channelName = request.target.channelName,
            streamUrl = request.target.streamUrl,
            streamUrlAlternatives = ScheduledRecordingEntity.encodeAlternatives(
                request.target.streamUrlAlternatives
            ),
            userAgent = request.target.userAgent,
            startAtEpochMs = request.startAtEpochMs,
            durationMinutes = request.durationMinutes,
            repeatDaysMask = request.repeatDaysMask,
            status = RecordingJobStatus.SCHEDULED,
            programStartTime = request.programStartTime,
            programEndTime = request.programEndTime,
            programDescription = request.target.programDescription,
            programCategory = request.target.programCategory,
            channelLogoUrl = request.target.channelLogoUrl
        )
        val id = recordingRepository.insert(entity)
        startScheduledRecording(entity.copy(id = id))
        Result.success(id)
    }

    private fun startScheduledRecording(entity: ScheduledRecordingEntity) {
        if (entity.startAtEpochMs <= System.currentTimeMillis()) {
            RecordingServiceLauncher.startScheduledRecording(appContext, entity.id)
        } else {
            scheduler.scheduleAlarm(entity)
        }
    }

    suspend fun toggleQuickProgramRecording(
        target: RecordingChannelTarget,
        programStartTime: Long,
        programEndTime: Long,
        isCurrentlyActive: Boolean,
        programName: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (isCurrentlyActive) {
            cancelProgramRecording(target.channelId, programStartTime)
            return@withContext Result.success(false)
        }
        val existing = recordingRepository.findActiveProgramSchedule(
            channelId = target.channelId,
            programStartTime = programStartTime
        )
        if (existing != null) {
            return@withContext Result.success(true)
        }
        val config = configRepository.currentConfig()
        val startAt = programStartTime - TimeUnit.MINUTES.toMillis(
            config.recordingStartBeforeMinutes.toLong()
        )
        val endAt = programEndTime + TimeUnit.MINUTES.toMillis(
            config.recordingStopAfterMinutes.toLong()
        )
        val durationMinutes = ((endAt - startAt) / 60_000L)
            .coerceAtLeast(1)
            .toInt()

        val request = ScheduleRecordingRequest(
            target = target,
            name = programName.ifBlank { target.channelName },
            startAtEpochMs = startAt,
            durationMinutes = durationMinutes,
            programStartTime = programStartTime,
            programEndTime = programEndTime
        )
        scheduleRecording(request).map { true }
    }

    suspend fun toggleQuickLiveRecording(
        target: RecordingChannelTarget,
        programEndTime: Long? = null,
        programName: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val active = recordingRepository.getActiveRecording()
        if (active != null) {
            if (active.channelId == target.channelId) {
                RecordingService.stop(appContext, active.id)
                waitUntilRecordingStopped(active.id)
                return@withContext Result.success(false)
            }
            RecordingService.stop(appContext, active.id)
            waitUntilRecordingStopped(active.id)
        }
        if (evaluateReady() != RecordingStorageAccessStatus.Ready) {
            return@withContext Result.failure(IllegalStateException("Almacenamiento no listo"))
        }

        val config = configRepository.currentConfig()
        val durationMinutes = if (programEndTime != null && programEndTime > System.currentTimeMillis()) {
            val endAt = programEndTime + TimeUnit.MINUTES.toMillis(config.recordingStopAfterMinutes.toLong())
            ((endAt - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1).toInt()
        } else {
            0
        }

        val entity = ScheduledRecordingEntity(
            name = programName?.trim()?.takeIf { it.isNotBlank() } ?: target.channelName,
            channelId = target.channelId,
            channelName = target.channelName,
            streamUrl = target.streamUrl,
            streamUrlAlternatives = ScheduledRecordingEntity.encodeAlternatives(
                target.streamUrlAlternatives
            ),
            userAgent = target.userAgent,
            startAtEpochMs = System.currentTimeMillis(),
            durationMinutes = durationMinutes,
            status = RecordingJobStatus.SCHEDULED,
            programEndTime = programEndTime,
            programDescription = target.programDescription,
            programCategory = target.programCategory,
            channelLogoUrl = target.channelLogoUrl
        )
        val id = recordingRepository.insert(entity)
        RecordingService.start(appContext, id)
        Result.success(true)
    }

    fun observeRecordingsForDisplay(): Flow<List<com.trama.trama.ui.content.model.RecordingItem>> =
        recordingRepository.observeVisibleRecordings()
            .onEach { entities -> scheduleDurationEnrichment(entities) }
            .map { entities -> mapRecordingsForDisplayFast(entities) }

    private fun mapRecordingsForDisplayFast(
        entities: List<ScheduledRecordingEntity>
    ): List<com.trama.trama.ui.content.model.RecordingItem> =
        entities.map { entity ->
            com.trama.trama.ui.content.RecordingDisplayMapper.toRecordingItem(
                context = appContext,
                entity = entity,
                fileDurationMinutes = entity.recordedDurationMinutes
            )
        }

    private fun scheduleDurationEnrichment(entities: List<ScheduledRecordingEntity>) {
        entities.filter { needsDurationEnrichment(it) }.forEach { entity ->
            if (durationEnrichmentJobs.containsKey(entity.id)) return@forEach
            durationEnrichmentJobs[entity.id] = backgroundScope.launch {
                try {
                    val current = recordingRepository.getById(entity.id) ?: return@launch
                    if (!needsDurationEnrichment(current)) return@launch
                    val probed = probeFileDurationIfAvailable(current)
                    persistProbedDurationIfNeeded(current, probed)
                } finally {
                    durationEnrichmentJobs.remove(entity.id)
                }
            }
        }
    }

    private fun needsDurationEnrichment(entity: ScheduledRecordingEntity): Boolean {
        if (entity.recordedDurationMinutes != null) return false
        if (entity.outputPath.isNullOrBlank() && entity.outputUri.isNullOrBlank()) return false
        return entity.status == RecordingJobStatus.COMPLETED ||
            entity.status == RecordingJobStatus.CANCELLED
    }

    private suspend fun persistProbedDurationIfNeeded(
        entity: ScheduledRecordingEntity,
        probedMinutes: Int?
    ) {
        if (probedMinutes == null || probedMinutes <= 0) return
        if (entity.status != RecordingJobStatus.COMPLETED &&
            entity.status != RecordingJobStatus.CANCELLED
        ) {
            return
        }
        if (entity.recordedDurationMinutes == probedMinutes) return
        recordingRepository.update(entity.copy(recordedDurationMinutes = probedMinutes))
    }

    private suspend fun probeFileDurationIfAvailable(entity: ScheduledRecordingEntity): Int? {
        if (entity.outputPath.isNullOrBlank() && entity.outputUri.isNullOrBlank()) return null
        if (entity.status == RecordingJobStatus.RECORDING) return null
        if (entity.status != RecordingJobStatus.COMPLETED &&
            entity.status != RecordingJobStatus.CANCELLED
        ) {
            return null
        }
        return RecordingDurationProbe.probeFileDurationMinutes(appContext, playbackResolver, entity)
    }

    suspend fun resolvePlaybackUrl(recordingId: Long): Result<String> = withContext(Dispatchers.IO) {
        val entity = recordingRepository.getById(recordingId)
            ?: return@withContext Result.failure(IllegalStateException("Grabación no encontrada"))
        playbackResolver.resolve(entity)
    }

    /** Descripción de la grabación tal y como se ve en la lista (categoría + sinopsis del programa), para el reproductor. */
    suspend fun displayDescription(recordingId: Long): String? = withContext(Dispatchers.IO) {
        recordingRepository.getById(recordingId)
            ?.let { com.trama.trama.ui.content.RecordingDisplayMapper.buildDescription(it) }
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun stopActiveRecording(recordingId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val entity = recordingRepository.getById(recordingId)
            ?: return@withContext Result.failure(IllegalStateException("Grabación no encontrada"))
        when (entity.status) {
            RecordingJobStatus.RECORDING -> {
                RecordingService.stop(appContext, entity.id)
            }
            RecordingJobStatus.SCHEDULED -> {
                scheduler.cancelAlarm(entity.id)
                recordingRepository.update(
                    entity.copy(status = RecordingJobStatus.CANCELLED, enabled = false)
                )
            }
            else -> return@withContext Result.failure(
                IllegalStateException("La grabación no está en curso")
            )
        }
        Result.success(Unit)
    }

    private suspend fun waitUntilRecordingStopped(recordingId: Long): Boolean {
        repeat(30) {
            val entity = recordingRepository.getById(recordingId) ?: return true
            if (entity.status != RecordingJobStatus.RECORDING) return true
            kotlinx.coroutines.delay(100)
        }
        return false
    }

    suspend fun releasePlaybackPin(recordingId: Long) = withContext(Dispatchers.IO) {
        playbackResolver.releasePlaybackPin(recordingId)
    }

    suspend fun deleteRecording(recordingId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val entity = recordingRepository.getById(recordingId)
            ?: return@withContext Result.failure(IllegalStateException("Grabación no encontrada"))
        scheduler.cancelAlarm(entity.id)
        if (entity.status == RecordingJobStatus.RECORDING) {
            RecordingService.stop(appContext, entity.id)
            if (!waitUntilRecordingStopped(entity.id)) {
                return@withContext Result.failure(
                    IllegalStateException("No se pudo detener la grabación a tiempo")
                )
            }
        }
        playbackResolver.releasePlaybackPin(recordingId)
        playbackResolver.cacheFileFor(
            entity.id,
            playbackResolver.fileNameFromDisplayPath(entity.outputPath) ?: "recording.ts"
        ).delete()
        outputFactory.deleteRecordingFile(entity, configRepository.currentConfig())
        recordingRepository.deleteById(entity.id)
        Result.success(Unit)
    }

    private suspend fun cancelProgramRecording(channelId: String, programStartTime: Long) {
        val existing = recordingRepository.findActiveProgramSchedule(channelId, programStartTime)
        val active = recordingRepository.getActiveRecording()?.takeIf {
            it.channelId == channelId && it.programStartTime == programStartTime
        }
        val matches = listOfNotNull(existing, active).distinctBy { it.id }
        matches.forEach { entity ->
            scheduler.cancelAlarm(entity.id)
            when (entity.status) {
                RecordingJobStatus.RECORDING -> {
                    RecordingService.stop(appContext, entity.id)
                    waitUntilRecordingStopped(entity.id)
                }
                else -> recordingRepository.update(
                    entity.copy(status = RecordingJobStatus.CANCELLED, enabled = false)
                )
            }
        }
    }

    fun observeChannelRecordingIconState(channelId: String): Flow<ProgramRecordingIconState> =
        recordingRepository.observeVisibleRecordings()
            .map { entities -> resolveChannelRecordingIconState(channelId, entities) }
            .distinctUntilChanged()

    private fun resolveChannelRecordingIconState(
        channelId: String,
        entities: List<ScheduledRecordingEntity>
    ): ProgramRecordingIconState {
        if (entities.any { it.status == RecordingJobStatus.RECORDING && it.channelId == channelId }) {
            return ProgramRecordingIconState.RECORDING
        }
        if (entities.any {
                it.status == RecordingJobStatus.SCHEDULED &&
                    it.channelId == channelId &&
                    it.enabled
            }
        ) {
            return ProgramRecordingIconState.SCHEDULED
        }
        return ProgramRecordingIconState.NONE
    }

    suspend fun loadProgramRecordingIconStates(
        channelId: String,
        programStartTimes: List<Long>
    ): Map<Long, ProgramRecordingIconState> = withContext(Dispatchers.IO) {
        val scheduled = recordingRepository.getScheduled()
        val active = recordingRepository.getActiveRecording()
        programStartTimes.associateWith { startTime ->
            when {
                active?.channelId == channelId && active.programStartTime == startTime ->
                    ProgramRecordingIconState.RECORDING
                scheduled.any {
                    it.channelId == channelId &&
                        it.programStartTime == startTime &&
                        it.enabled
                } -> ProgramRecordingIconState.SCHEDULED
                else -> ProgramRecordingIconState.NONE
            }
        }
    }

}

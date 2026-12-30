package com.trama.trama.recording

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)
    private val recordingInProgress = AtomicBoolean(false)
    private var activeRecordingId: Long? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RecordingAlarmContract.ACTION_STOP -> {
                val recordingId = intent.getLongExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, -1L)
                val activeId = activeRecordingId
                val targetId = when {
                    recordingId > 0L -> recordingId
                    activeId != null && activeId > 0L -> activeId
                    else -> null
                }
                val shouldStop = recordingId <= 0L || activeId == null || recordingId == activeId
                if (shouldStop) {
                    cancelled.set(true)
                }
                targetId?.let { id ->
                    serviceScope.launch {
                        if (!recordingInProgress.get()) {
                            markStopRequested(id)
                        }
                    }
                }
                return START_STICKY
            }
            RecordingAlarmContract.ACTION_START -> {
                val recordingId = intent.getLongExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, -1L)
                if (recordingId <= 0L) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (recordingInProgress.get()) {
                    val currentId = activeRecordingId
                    if (currentId == recordingId) {
                        return START_STICKY
                    }
                    TramaLog.w(TAG, "Grabación id=$currentId en curso; ignorando id=$recordingId")
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                cancelled.set(false)
                activeRecordingId = recordingId
                recordingInProgress.set(true)
                startForegroundForRecording(
                    recordingId = recordingId,
                    label = getString(com.trama.trama.R.string.recording_notification_title)
                )
                serviceScope.launch {
                    try {
                        runRecording(recordingId)
                    } catch (error: Exception) {
                        TramaLog.e(TAG, "Error inesperado en grabación id=$recordingId", error)
                        handleUnexpectedFailure(recordingId)
                    } finally {
                        recordingInProgress.set(false)
                        if (activeRecordingId == recordingId) {
                            activeRecordingId = null
                        }
                        releaseWakeLock()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(startId)
                    }
                }
                return START_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        TramaLog.d(TAG, "App cerrada desde recientes; la grabación continúa en segundo plano")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundForRecording(recordingId: Long, label: String) {
        acquireWakeLock()
        RecordingNotificationHelper.ensureChannel(this)
        val notification = RecordingNotificationHelper.buildForegroundNotification(
            context = this,
            recordingId = recordingId,
            channelName = label
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                RecordingAlarmContract.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(RecordingAlarmContract.FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun updateForegroundNotification(recordingId: Long, entity: ScheduledRecordingEntity) {
        val label = entity.channelName.takeIf { it.isNotBlank() } ?: entity.name
        val notification = RecordingNotificationHelper.buildForegroundNotification(
            context = this,
            recordingId = recordingId,
            channelName = label
        )
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(RecordingAlarmContract.FOREGROUND_NOTIFICATION_ID, notification)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Trama:RecordingService"
        ).apply {
            setReferenceCounted(false)
            // Red de seguridad, no un límite de duración de grabación: la liberación normal
            // sigue ocurriendo en el finally de runRecording()/onDestroy(). Este timeout amplio
            // solo evita que el wake lock quede indefinidamente retenido si algo (p. ej. una
            // lectura de red colgada) impidiera llegar a esa liberación normal.
            acquire(SAFETY_WAKELOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock ->
            if (lock.isHeld) {
                runCatching { lock.release() }
            }
        }
        wakeLock = null
    }

    private suspend fun runRecording(recordingId: Long) {
        val app = TramaApplication.from(this)
        val repository = app.container.recordingRepository
        val configRepository = app.container.configRepository
        val outputFactory = app.container.recordingOutputFactory
        val playbackResolver = app.container.recordingPlaybackResolver
        val scheduler = app.container.recordingScheduler
        val tsRecorder = TsStreamRecorder()
        val hlsRecorder = FfmpegHlsRecorder()

        val entity = repository.getById(recordingId) ?: return
        if (entity.status == RecordingJobStatus.CANCELLED) return

        updateForegroundNotification(recordingId, entity)

        val config = configRepository.currentConfig()
        val fileName = RecordingFilenameBuilder.build(entity.name, "ts")
        val mimeType = "video/mp2t"

        val outputResult = outputFactory.create(config, fileName, mimeType)
        if (isStopRequested(recordingId)) {
            runCatching { outputResult.getOrNull()?.close() }
            markCancelled(repository, entity)
            return
        }
        val output = outputResult.getOrElse { error ->
            TramaLog.w(TAG, "No se pudo crear salida de grabación", error)
            RecordingFailureNotifier.markFailedAndNotify(
                context = this,
                repository = repository,
                entity = entity,
                message = RecordingFailureNotifier.genericFailureMessage(this, entity)
            )
            return
        }

        val outputUri = when (output) {
            is RecordingOutputHandle.Local -> output.documentUri.toString()
            is RecordingOutputHandle.LocalFile -> "file://${output.file.absolutePath}"
            is RecordingOutputHandle.Smb -> "smb:${output.displayPath}"
        }
        val recordingEntity = entity.copy(
            status = RecordingJobStatus.RECORDING,
            outputPath = output.displayPath,
            outputUri = outputUri,
            recordingStartedAtEpochMs = System.currentTimeMillis()
        )
        repository.update(recordingEntity)
        scheduler.cancelAlarm(recordingId)

        if (isStopRequested(recordingId)) {
            runCatching { output.close() }
            outputFactory.deleteRecordingFile(recordingEntity, config)
            markCancelled(repository, recordingEntity)
            return
        }

        val probed = RecordingEntryProbe.probeEntity(entity)
        if (probed == null) {
            TramaLog.w(TAG, "URL de grabación no compatible: ${entity.streamUrl}")
            runCatching { output.close() }
            outputFactory.deleteRecordingFile(recordingEntity, config)
            RecordingFailureNotifier.markFailedAndNotify(
                context = this,
                repository = repository,
                entity = recordingEntity,
                message = RecordingFailureNotifier.channelUnavailableMessage(this, recordingEntity)
            )
            return
        }

        TramaLog.d(TAG, "Grabación id=$recordingId formato=${probed.format} url=${probed.recordingUrl} (${probed.source})")

        val stopAtEpochMs = if (recordingEntity.durationMinutes > 0) {
            System.currentTimeMillis() + recordingEntity.durationMinutes * 60_000L
        } else {
            null
        }

        var hlsMediaDurationSec: Double? = null
        val recordResult = when (probed.format) {
            RecordingStreamFormat.TS -> {
                TramaLog.d(TAG, "Usando TsStreamRecorder")
                tsRecorder.record(
                    url = probed.recordingUrl,
                    userAgent = entity.userAgent,
                    output = output.outputStream,
                    stopAtEpochMs = stopAtEpochMs,
                    cancelled = { cancelled.get() }
                )
            }
            RecordingStreamFormat.M3U8 -> {
                TramaLog.d(TAG, "Usando FfmpegHlsRecorder")
                hlsRecorder.record(
                    context = this,
                    mediaPlaylistUrl = probed.recordingUrl,
                    userAgent = entity.userAgent,
                    output = output.outputStream,
                    stopAtEpochMs = stopAtEpochMs,
                    cancelled = { cancelled.get() }
                ).onSuccess { outcome ->
                    hlsMediaDurationSec = outcome.recordedDurationSec
                }
            }
        }

        if (recordResult.isFailure) {
            TramaLog.w(TAG, "Grabación fallida id=$recordingId", recordResult.exceptionOrNull())
        }

        runCatching {
            val closeTimeout = if (cancelled.get()) STOP_OUTPUT_CLOSE_TIMEOUT_MS else OUTPUT_CLOSE_TIMEOUT_MS
            withTimeout(closeTimeout) { output.close() }
        }.onFailure { error ->
            TramaLog.w(TAG, "Cierre de salida lento o fallido id=$recordingId", error)
        }

        val hasBytes = outputHasBytes(recordingEntity, config, app) || recordResult.isSuccess
        val wasCancelled = cancelled.get()
        val finalStatus = when {
            hasBytes -> RecordingJobStatus.COMPLETED
            wasCancelled -> RecordingJobStatus.CANCELLED
            recordResult.isSuccess -> RecordingJobStatus.COMPLETED
            else -> RecordingJobStatus.FAILED
        }
        val endedAt = System.currentTimeMillis()
        if (!hasBytes && finalStatus == RecordingJobStatus.FAILED) {
            outputFactory.deleteRecordingFile(recordingEntity, config)
            RecordingFailureNotifier.markFailedAndNotify(
                context = this,
                repository = repository,
                entity = recordingEntity.copy(programEndTime = endedAt),
                message = RecordingFailureNotifier.channelUnavailableMessage(this, recordingEntity)
            )
            return
        }

        repository.update(
            recordingEntity.copy(
                status = finalStatus,
                enabled = finalStatus != RecordingJobStatus.CANCELLED,
                programEndTime = endedAt
            )
        )

        if (hasBytes && finalStatus == RecordingJobStatus.COMPLETED) {
            val recordedDurationMinutes = resolveRecordedDurationMinutes(
                recordingEntity = recordingEntity,
                endedAt = endedAt,
                mediaDurationSec = hlsMediaDurationSec,
                playbackResolver = playbackResolver
            )
            repository.update(
                recordingEntity.copy(
                    status = finalStatus,
                    enabled = true,
                    programEndTime = endedAt,
                    recordedDurationMinutes = recordedDurationMinutes
                )
            )
        }

        if (finalStatus == RecordingJobStatus.COMPLETED && recordingEntity.repeatDaysMask != 0) {
            scheduleNextRepeat(repository, scheduler, recordingEntity)
        }
    }

    private suspend fun outputHasBytes(
        entity: ScheduledRecordingEntity,
        config: com.trama.trama.data.local.model.AppConfig,
        app: TramaApplication
    ): Boolean = RecordingOutputVerifier.hasBytes(
        context = this,
        config = config,
        storageManager = app.container.recordingStorageManager,
        playbackResolver = app.container.recordingPlaybackResolver,
        smbClient = app.container.recordingSmbClient,
        entity = entity
    )

    private fun isStopRequested(recordingId: Long): Boolean {
        if (!cancelled.get()) return false
        val activeId = activeRecordingId
        return activeId == null || activeId == recordingId
    }

    private suspend fun markStopRequested(recordingId: Long) {
        val repository = TramaApplication.from(this).container.recordingRepository
        val entity = repository.getById(recordingId) ?: return
        if (entity.status != RecordingJobStatus.RECORDING) return
        markCancelled(repository, entity)
    }

    private suspend fun markCancelled(
        repository: com.trama.trama.data.repository.RecordingRepository,
        entity: ScheduledRecordingEntity
    ) {
        if (entity.status == RecordingJobStatus.CANCELLED) return
        repository.update(entity.copy(status = RecordingJobStatus.CANCELLED, enabled = false))
    }

    private suspend fun scheduleNextRepeat(
        repository: com.trama.trama.data.repository.RecordingRepository,
        scheduler: RecordingScheduler,
        completed: ScheduledRecordingEntity
    ) {
        val calendar = Calendar.getInstance().apply { timeInMillis = completed.startAtEpochMs }
        val nextStart = RecordingRepeatDays.nextOccurrenceAfter(
            afterEpochMs = System.currentTimeMillis(),
            hourOfDay = calendar.get(Calendar.HOUR_OF_DAY),
            minute = calendar.get(Calendar.MINUTE),
            repeatMask = completed.repeatDaysMask
        ) ?: return

        val nextEntity = completed.copy(
            id = 0,
            startAtEpochMs = nextStart,
            status = RecordingJobStatus.SCHEDULED,
            outputPath = null,
            outputUri = null,
            recordedDurationMinutes = null,
            createdAtEpochMs = System.currentTimeMillis()
        )
        val newId = repository.insert(nextEntity)
        scheduler.scheduleAlarm(nextEntity.copy(id = newId))
    }

    private suspend fun handleUnexpectedFailure(recordingId: Long) {
        val app = TramaApplication.from(this)
        val repository = app.container.recordingRepository
        val outputFactory = app.container.recordingOutputFactory
        val configRepository = app.container.configRepository
        val entity = repository.getById(recordingId) ?: return
        if (entity.status == RecordingJobStatus.CANCELLED) return
        runCatching {
            outputFactory.deleteRecordingFile(entity, configRepository.currentConfig())
        }
        RecordingFailureNotifier.markFailedAndNotify(
            context = this,
            repository = repository,
            entity = entity,
            message = RecordingFailureNotifier.channelUnavailableMessage(this, entity)
        )
    }

    private suspend fun resolveRecordedDurationMinutes(
        recordingEntity: ScheduledRecordingEntity,
        endedAt: Long,
        mediaDurationSec: Double?,
        playbackResolver: RecordingPlaybackResolver
    ): Int {
        val finalizedEntity = recordingEntity.copy(
            status = RecordingJobStatus.COMPLETED,
            programEndTime = endedAt
        )
        RecordingDurationProbe.probeFileDurationMinutes(
            context = this,
            playbackResolver = playbackResolver,
            entity = finalizedEntity
        )?.let { return it }

        mediaDurationSec
            ?.takeIf { it > 0.0 }
            ?.let { return RecordingDurationProbe.secondsToDisplayMinutes(it) }

        return estimateRecordedDurationMinutes(recordingEntity, endedAt)
    }

    private fun estimateRecordedDurationMinutes(
        entity: ScheduledRecordingEntity,
        endedAtEpochMs: Long
    ): Int {
        val startedAt = entity.recordingStartedAtEpochMs ?: entity.startAtEpochMs
        val elapsedMinutes = ((endedAtEpochMs - startedAt) / 60_000L).toInt()
        return elapsedMinutes.coerceAtLeast(1)
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val OUTPUT_CLOSE_TIMEOUT_MS = 30_000L
        private const val STOP_OUTPUT_CLOSE_TIMEOUT_MS = 5_000L
        private const val SAFETY_WAKELOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        fun start(context: Context, recordingId: Long) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = RecordingAlarmContract.ACTION_START
                putExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, recordingId)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context, recordingId: Long? = null) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = RecordingAlarmContract.ACTION_STOP
                recordingId?.let { putExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, it) }
            }
            context.startForegroundService(intent)
        }
    }
}

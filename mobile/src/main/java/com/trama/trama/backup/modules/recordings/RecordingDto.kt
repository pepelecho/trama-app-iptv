package com.trama.trama.backup.modules.recordings

/**
 * Espejo de [com.trama.trama.data.local.entities.ScheduledRecordingEntity]. `id` se omite (se
 * regenera al restaurar): nada fuera de esta tabla lo referencia, y [com.trama.trama.recording.RecordingScheduler]
 * resincroniza alarmas/estado desde cero a partir del contenido de la tabla en cada arranque.
 */
data class RecordingDto(
    val name: String,
    val channelId: String,
    val channelName: String,
    val streamUrl: String,
    val streamUrlAlternatives: String,
    val userAgent: String?,
    val startAtEpochMs: Long,
    val durationMinutes: Int,
    val recordedDurationMinutes: Int?,
    val repeatDaysMask: Int,
    val enabled: Boolean,
    val status: String,
    val outputPath: String?,
    val outputUri: String?,
    val createdAtEpochMs: Long,
    val recordingStartedAtEpochMs: Long?,
    val programStartTime: Long?,
    val programEndTime: Long?,
    val programDescription: String?,
    val programCategory: String?,
    val channelLogoUrl: String?
)

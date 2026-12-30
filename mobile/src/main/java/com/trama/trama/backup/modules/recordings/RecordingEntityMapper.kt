package com.trama.trama.backup.modules.recordings

import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus

fun ScheduledRecordingEntity.toDto(): RecordingDto = RecordingDto(
    name = name,
    channelId = channelId,
    channelName = channelName,
    streamUrl = streamUrl,
    streamUrlAlternatives = streamUrlAlternatives,
    userAgent = userAgent,
    startAtEpochMs = startAtEpochMs,
    durationMinutes = durationMinutes,
    recordedDurationMinutes = recordedDurationMinutes,
    repeatDaysMask = repeatDaysMask,
    enabled = enabled,
    status = status.name,
    outputPath = outputPath,
    outputUri = outputUri,
    createdAtEpochMs = createdAtEpochMs,
    recordingStartedAtEpochMs = recordingStartedAtEpochMs,
    programStartTime = programStartTime,
    programEndTime = programEndTime,
    programDescription = programDescription,
    programCategory = programCategory,
    channelLogoUrl = channelLogoUrl
)

fun RecordingDto.toEntity(): ScheduledRecordingEntity = ScheduledRecordingEntity(
    id = 0L,
    name = name,
    channelId = channelId,
    channelName = channelName,
    streamUrl = streamUrl,
    streamUrlAlternatives = streamUrlAlternatives,
    userAgent = userAgent,
    startAtEpochMs = startAtEpochMs,
    durationMinutes = durationMinutes,
    recordedDurationMinutes = recordedDurationMinutes,
    repeatDaysMask = repeatDaysMask,
    enabled = enabled,
    status = runCatching { RecordingJobStatus.valueOf(status) }.getOrDefault(RecordingJobStatus.SCHEDULED),
    outputPath = outputPath,
    outputUri = outputUri,
    createdAtEpochMs = createdAtEpochMs,
    recordingStartedAtEpochMs = recordingStartedAtEpochMs,
    programStartTime = programStartTime,
    programEndTime = programEndTime,
    programDescription = programDescription,
    programCategory = programCategory,
    channelLogoUrl = channelLogoUrl
)

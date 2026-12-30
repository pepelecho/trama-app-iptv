package com.trama.trama.recording

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import java.util.concurrent.TimeUnit

fun TvChannel.toRecordingTarget(program: TvProgram? = null): RecordingChannelTarget? {
    val url = streamUrl?.trim().orEmpty()
    if (url.isBlank()) return null
    return RecordingChannelTarget(
        channelId = id,
        channelName = name,
        streamUrl = url,
        streamUrlAlternatives = streamUrlAlternatives,
        userAgent = userAgent,
        channelLogoUrl = logoUrl.takeIf { it.isNotBlank() },
        programDescription = program?.description,
        programCategory = program?.category
    )
}

fun buildProgramScheduleRequest(
    channel: TvChannel,
    program: TvProgram,
    config: AppConfig,
    target: RecordingChannelTarget
): ScheduleRecordingRequest {
    val startAt = program.startTime - TimeUnit.MINUTES.toMillis(
        config.recordingStartBeforeMinutes.toLong()
    )
    val endAt = program.endTime + TimeUnit.MINUTES.toMillis(
        config.recordingStopAfterMinutes.toLong()
    )
    val durationMinutes = ((endAt - startAt) / 60_000L).coerceAtLeast(1).toInt()
    return ScheduleRecordingRequest(
        target = target,
        name = program.name.ifBlank { channel.name },
        startAtEpochMs = startAt,
        durationMinutes = durationMinutes,
        programStartTime = program.startTime,
        programEndTime = program.endTime
    )
}

fun buildProgramScheduleDefaults(
    channel: TvChannel,
    program: TvProgram,
    config: AppConfig
): ScheduleRecordingDialog.Defaults {
    val request = buildProgramScheduleRequest(
        channel = channel,
        program = program,
        config = config,
        target = channel.toRecordingTarget(program)!!
    )
    return ScheduleRecordingDialog.Defaults(
        name = request.name,
        startAtEpochMs = request.startAtEpochMs,
        durationMinutes = request.durationMinutes,
        programStartTime = request.programStartTime,
        programEndTime = request.programEndTime
    )
}

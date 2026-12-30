package com.trama.trama.backup.modules.playlists

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType

fun PlaylistEntity.toDto(): PlaylistDto = PlaylistDto(
    id = id,
    name = name,
    type = type.name,
    enabled = enabled,
    position = position,
    createdAt = createdAt,
    lastUpdate = lastUpdate,
    expirationDate = expirationDate,
    serverUrl = serverUrl,
    username = username,
    password = password,
    outputFormat = outputFormat?.name,
    m3uUrl = m3uUrl,
    epgUrl = epgUrl,
    selectedCategories = selectedCategories,
    includeLive = includeLive,
    includeTv = includeTv,
    includeVod = includeVod,
    catchupType = catchupType.name,
    catchupDurationDays = catchupDurationDays,
    catchupOffsetSeconds = catchupOffsetSeconds,
    userAgent = userAgent,
    logoPriority = logoPriority.name,
    autoUpdate = autoUpdate,
    updateIntervalHours = updateIntervalHours
)

/** Solo debe llamarse sobre un [PlaylistDto] ya validado (enums garantizados conocidos). */
fun PlaylistDto.toEntity(): PlaylistEntity = PlaylistEntity(
    id = id,
    name = name,
    type = PlaylistType.valueOf(type),
    enabled = enabled,
    position = position,
    createdAt = createdAt,
    lastUpdate = lastUpdate,
    expirationDate = expirationDate,
    serverUrl = serverUrl,
    username = username,
    password = password,
    outputFormat = outputFormat?.let(OutputFormat::valueOf),
    m3uUrl = m3uUrl,
    epgUrl = epgUrl,
    selectedCategories = selectedCategories,
    includeLive = includeLive,
    includeTv = includeTv,
    includeVod = includeVod,
    catchupType = CatchupType.valueOf(catchupType),
    catchupDurationDays = catchupDurationDays,
    catchupOffsetSeconds = catchupOffsetSeconds,
    userAgent = userAgent,
    logoPriority = LogoPriority.valueOf(logoPriority),
    autoUpdate = autoUpdate,
    updateIntervalHours = updateIntervalHours,
    catalogContentRevision = 0L
)

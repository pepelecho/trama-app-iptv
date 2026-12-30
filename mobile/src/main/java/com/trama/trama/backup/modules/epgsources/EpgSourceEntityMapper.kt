package com.trama.trama.backup.modules.epgsources

import com.trama.trama.data.local.entities.EpgSourceEntity

fun EpgSourceEntity.toDto(): EpgSourceDto = EpgSourceDto(
    playlistId = playlistId,
    name = name,
    url = url,
    timeShift = timeShift,
    isDefault = isDefault,
    enabled = enabled,
    position = position,
    cacheRetentionHours = cacheRetentionHours,
    updateIntervalHours = updateIntervalHours
)

fun EpgSourceDto.toEntity(): EpgSourceEntity = EpgSourceEntity(
    id = 0L,
    playlistId = playlistId,
    name = name,
    url = url,
    timeShift = timeShift,
    isDefault = isDefault,
    enabled = enabled,
    position = position,
    cacheRetentionHours = cacheRetentionHours,
    updateIntervalHours = updateIntervalHours
)

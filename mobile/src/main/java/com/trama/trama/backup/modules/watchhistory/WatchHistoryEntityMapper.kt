package com.trama.trama.backup.modules.watchhistory

import com.trama.trama.data.local.entities.WatchHistoryEntryEntity

fun WatchHistoryEntryEntity.toDto(): WatchHistoryEntryDto = WatchHistoryEntryDto(
    itemKey = itemKey,
    payloadJson = payloadJson,
    watchedAt = watchedAt
)

fun WatchHistoryEntryDto.toEntity(): WatchHistoryEntryEntity = WatchHistoryEntryEntity(
    id = 0L,
    itemKey = itemKey,
    payloadJson = payloadJson,
    watchedAt = watchedAt
)

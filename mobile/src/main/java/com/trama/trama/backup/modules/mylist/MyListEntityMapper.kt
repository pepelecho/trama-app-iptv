package com.trama.trama.backup.modules.mylist

import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.enums.MyListEntryType

fun MyListEntryEntity.toDto(): MyListEntryDto = MyListEntryDto(
    entryType = entryType.name,
    itemKey = itemKey,
    payloadJson = payloadJson,
    addedAt = addedAt
)

/** Solo debe llamarse sobre un [MyListEntryDto] ya validado (entryType garantizado conocido). */
fun MyListEntryDto.toEntity(): MyListEntryEntity = MyListEntryEntity(
    id = 0L,
    entryType = MyListEntryType.valueOf(entryType),
    itemKey = itemKey,
    payloadJson = payloadJson,
    addedAt = addedAt
)

package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "watch_history_entries",
    indices = [Index(value = ["itemKey"], unique = true)]
)
data class WatchHistoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemKey: String,
    val payloadJson: String,
    val watchedAt: Long = System.currentTimeMillis()
)

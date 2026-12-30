package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.trama.trama.data.local.enums.MyListEntryType

@Entity(
    tableName = "my_list_entries",
    indices = [Index(value = ["itemKey"], unique = true)]
)
data class MyListEntryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val entryType: MyListEntryType,
    val itemKey: String,
    val payloadJson: String,
    val addedAt: Long = System.currentTimeMillis()
)

@file:Suppress("unused")

package com.trama.trama.data.local.converters

import androidx.room.TypeConverter
import com.trama.trama.data.local.enums.MyListEntryType
import com.trama.trama.data.local.enums.RecordingJobStatus

object UserSettingsConverters {

    @TypeConverter
    fun fromMyListEntryType(value: MyListEntryType): String = value.name

    @TypeConverter
    fun toMyListEntryType(value: String): MyListEntryType = MyListEntryType.valueOf(value)

    @TypeConverter
    fun fromRecordingJobStatus(value: RecordingJobStatus): String = value.name

    @TypeConverter
    fun toRecordingJobStatus(value: String): RecordingJobStatus = RecordingJobStatus.valueOf(value)
}

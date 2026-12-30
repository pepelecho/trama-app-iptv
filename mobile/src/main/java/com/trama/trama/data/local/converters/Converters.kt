@file:Suppress("unused") // Room invoca los @TypeConverter en compilación; no hay llamadas directas desde Kotlin.

package com.trama.trama.data.local.converters

import androidx.room.TypeConverter
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType

/** Type converters for Room enums; referenced from [com.trama.trama.data.local.database.TramaDatabase]. */
object Converters {

    @TypeConverter
    fun fromPlaylistType(value: PlaylistType): String {
        return value.name
    }

    @TypeConverter
    fun toPlaylistType(value: String): PlaylistType {
        return PlaylistType.valueOf(value)
    }

    @TypeConverter
    fun fromOutputFormat(value: OutputFormat?): String? {
        return value?.name
    }

    @TypeConverter
    fun toOutputFormat(value: String?): OutputFormat? {
        return value?.let {
            OutputFormat.valueOf(it)
        }
    }

    @TypeConverter
    fun fromLogoPriority(value: LogoPriority): String {
        return value.name
    }

    @TypeConverter
    fun toLogoPriority(value: String): LogoPriority {
        return LogoPriority.fromStored(value)
    }

    @TypeConverter
    fun fromCatchupType(value: CatchupType): String = value.name

    @TypeConverter
    fun toCatchupType(value: String): CatchupType = CatchupType.fromStored(value)

    @TypeConverter
    fun fromCategoryKind(value: CategoryKind): String = value.name

    @TypeConverter
    fun toCategoryKind(value: String): CategoryKind = CategoryKind.valueOf(value)
}
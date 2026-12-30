package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "epg_sources")
data class EpgSourceEntity(

    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val playlistId: Long,

    val name: String,

    val url: String,

    /** Desfase en minutos (+ adelanta / - retrasa la guía). */
    val timeShift: Int = 0,

    val isDefault: Boolean = false,

    val enabled: Boolean = true,

    val position: Int = 0,

    /** Horas que se conserva la guía en disco (múltiplo de 24 = días). */
    val cacheRetentionHours: Int = DEFAULT_CACHE_RETENTION_HOURS,

    /** Intervalo en horas para volver a descargar la guía desde la red. Null = manual. */
    val updateIntervalHours: Int? = DEFAULT_UPDATE_INTERVAL_HOURS
) {
    companion object {
        const val DEFAULT_CACHE_RETENTION_HOURS = 7 * 24
        const val DEFAULT_UPDATE_INTERVAL_HOURS = 24
    }
}

package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType

@Entity(tableName = "playlists")
data class PlaylistEntity(

    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val name: String,

    val type: PlaylistType,

    val enabled: Boolean = true,

    val position: Int = 0,

    val createdAt: Long,

    val lastUpdate: Long? = null,

    val expirationDate: Long? = null,

    // XTREAM
    val serverUrl: String? = null,

    val username: String? = null,

    val password: String? = null,

    val outputFormat: OutputFormat? = null,

    // M3U
    val m3uUrl: String? = null,

    val epgUrl: String? = null,

    // Categorías
    val selectedCategories: String = "",

    // Contenido
    val includeLive: Boolean = true,

    val includeTv: Boolean = true,

    val includeVod: Boolean = true,

    // Futuro / bajo demanda
    val catchupType: CatchupType = CatchupType.NONE,

    /** Días de catch-up; 0 = usar duración del canal (tv_archive_duration). */
    val catchupDurationDays: Int = 0,

    /** Desplazamiento del inicio de reproducción catch-up en segundos. */
    val catchupOffsetSeconds: Int = 0,

    // Avanzado
    val userAgent: String? = null,

    val logoPriority: LogoPriority,

    val autoUpdate: Boolean = false,

    val updateIntervalHours: Int? = 24,

    /** Incrementa solo cuando se sustituye el caché de contenido en disco. */
    val catalogContentRevision: Long = 0L
)

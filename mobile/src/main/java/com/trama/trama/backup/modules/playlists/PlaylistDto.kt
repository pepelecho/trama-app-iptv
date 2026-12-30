package com.trama.trama.backup.modules.playlists

/**
 * Espejo de [com.trama.trama.data.local.entities.PlaylistEntity]. A diferencia de otros módulos,
 * aquí SÍ se conserva [id]: es la clave que Mi Lista y Continuar viendo referencian dentro de su
 * `payloadJson` (`playlistId`), así que debe sobrevivir intacta a la restauración.
 *
 * `catalogContentRevision` se excluye a propósito: es un contador local de invalidación de caché
 * de disco, sin significado fuera del dispositivo que lo generó.
 */
data class PlaylistDto(
    val id: Long,
    val name: String,
    val type: String,
    val enabled: Boolean,
    val position: Int,
    val createdAt: Long,
    val lastUpdate: Long?,
    val expirationDate: Long?,
    val serverUrl: String?,
    val username: String?,
    val password: String?,
    val outputFormat: String?,
    val m3uUrl: String?,
    val epgUrl: String?,
    val selectedCategories: String,
    val includeLive: Boolean,
    val includeTv: Boolean,
    val includeVod: Boolean,
    val catchupType: String,
    val catchupDurationDays: Int,
    val catchupOffsetSeconds: Int,
    val userAgent: String?,
    val logoPriority: String,
    val autoUpdate: Boolean,
    val updateIntervalHours: Int?
)

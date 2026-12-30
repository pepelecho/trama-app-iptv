package com.trama.trama.backup.modules.epgsources

/**
 * Espejo de [com.trama.trama.data.local.entities.EpgSourceEntity]. `id` se omite (se regenera al
 * restaurar; nada fuera de esta tabla lo referencia). `playlistId` sí se conserva: apunta al id de
 * [com.trama.trama.backup.modules.playlists.PlaylistDto], que ese módulo sí preserva.
 */
data class EpgSourceDto(
    val playlistId: Long,
    val name: String,
    val url: String,
    val timeShift: Int,
    val isDefault: Boolean,
    val enabled: Boolean,
    val position: Int,
    val cacheRetentionHours: Int,
    val updateIntervalHours: Int?
)

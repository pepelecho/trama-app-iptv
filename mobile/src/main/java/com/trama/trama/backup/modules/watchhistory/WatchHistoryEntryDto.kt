package com.trama.trama.backup.modules.watchhistory

/**
 * Espejo de [com.trama.trama.data.local.entities.WatchHistoryEntryEntity]. `id` se omite (nada lo
 * referencia fuera de esta tabla). `payloadJson` puede incluir un `playlistId`; no se valida esa
 * referencia al restaurar por el mismo motivo que en Mi Lista (ver [MyListEntryDto]).
 */
data class WatchHistoryEntryDto(
    val itemKey: String,
    val payloadJson: String,
    val watchedAt: Long
)

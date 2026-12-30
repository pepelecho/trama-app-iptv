package com.trama.trama.backup.modules.mylist

/**
 * Espejo de [com.trama.trama.data.local.entities.MyListEntryEntity] — cubre a la vez "Mi Lista",
 * "Favoritos" y "Recordatorios" (de programa y de eventos deportivos), porque en este proyecto los
 * tres viven en la misma tabla, distinguidos por [entryType]/`itemKey`.
 *
 * Se omite `id` a propósito: nada fuera de esta tabla lo referencia (a diferencia de
 * `PlaylistEntity.id`), así que se regenera libremente al restaurar; lo único que debe
 * mantenerse único es `itemKey`.
 *
 * `payloadJson` incluye en algunos casos un `playlistId` que referencia una fila de Playlists. No
 * se valida esa referencia al restaurar (ver comentario en [MyListBackupHandler]): la limpieza de
 * entradas huérfanas ya la hace `UserSavedContentReconciler` tras cada sincronización de
 * playlists, que es lo que ocurre de forma natural después de restaurar.
 */
data class MyListEntryDto(
    val entryType: String,
    val itemKey: String,
    val payloadJson: String,
    val addedAt: Long
)

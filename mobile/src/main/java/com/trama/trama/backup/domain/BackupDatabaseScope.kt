package com.trama.trama.backup.domain

/**
 * A qué base de datos Room pertenecen los cambios de un módulo. `TramaDatabase` y
 * `UserSettingsDatabase` son bases físicamente distintas — Room no ofrece una transacción atómica
 * real entre ambas — así que el orquestador de restauración necesita saber a cuál pertenece cada
 * módulo para agrupar la escritura por base de datos (ver `RestoreCoordinator`).
 */
enum class BackupDatabaseScope {
    TRAMA_DATABASE,
    USER_SETTINGS_DATABASE
}

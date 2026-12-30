package com.trama.trama.backup.domain

/**
 * Vive dentro del payload cifrado (no en el header en claro). [moduleVersions] permite validar,
 * módulo a módulo, si un backup más antiguo o más nuevo es compatible antes de restaurar nada.
 */
data class BackupManifest(
    val backupId: String,
    val createdAtEpochMillis: Long,
    val formatVersion: Int,
    val tramaVersionName: String,
    val moduleVersions: Map<String, Int>,
    /** "tv" o "mobile": solo informativo (al restaurar todo se copia tal cual). `null` en respaldos anteriores. */
    val sourcePlatform: String? = null
)

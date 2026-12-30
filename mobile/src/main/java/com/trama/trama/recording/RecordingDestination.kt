package com.trama.trama.recording

import com.trama.trama.data.local.entities.SmbServerEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType

/**
 * Traduce lo que se elige en el gestor de archivos al destino de las grabaciones. El grabador sigue
 * leyendo los mismos campos de [AppConfig] de siempre; solo cambia cómo se rellenan.
 */
object RecordingDestination {

    /** Carpeta [path] (relativa al recurso compartido; vacía = raíz) de [server]. */
    fun smb(config: AppConfig, server: SmbServerEntity, path: String): AppConfig = config.copy(
        recordingStorageType = RecordingStorageType.SMB,
        recordingSmbHost = server.host,
        recordingSmbShare = server.share,
        recordingSmbUsername = server.username,
        recordingSmbPassword = server.password,
        recordingSmbPath = path.trim().ifEmpty { null },
        recordingSmbConnected = true
    )

    /** Carpeta local [path]: almacenamiento interno por ruta (sin árbol SAF). */
    fun local(config: AppConfig, path: String): AppConfig = config.copy(
        recordingStorageType = RecordingStorageType.INTERNAL,
        recordingInternalFolder = path,
        recordingStorageTreeUri = null
    )
}

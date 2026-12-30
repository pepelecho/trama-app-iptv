package com.trama.trama.backup.storage

import android.content.Context
import com.trama.trama.recording.RecordingSmbClient
import com.trama.trama.recording.RecordingSmbConfig
import java.io.File
import java.util.UUID

/**
 * Descarga un archivo arbitrario de un recurso SMB (elegido por el usuario navegando con
 * [com.trama.trama.recording.SmbFilePickerDialog]) a un archivo temporal y devuelve sus bytes.
 * Reutiliza [RecordingSmbClient.copyFileAtRelativePathTo] sin modificarlo.
 */
class BackupSmbFileReader(
    private val context: Context,
    private val smbClient: RecordingSmbClient
) {
    suspend fun read(config: RecordingSmbConfig, relativePath: String): Result<ByteArray> {
        val tempFile = File(context.cacheDir, "backup_import_${UUID.randomUUID()}.tmp")
        return try {
            smbClient.copyFileAtRelativePathTo(config, relativePath, tempFile).map {
                tempFile.readBytes()
            }
        } finally {
            tempFile.delete()
        }
    }
}

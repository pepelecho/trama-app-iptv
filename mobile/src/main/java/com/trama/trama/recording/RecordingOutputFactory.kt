package com.trama.trama.recording

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType
import java.io.Closeable
import java.io.OutputStream
import androidx.core.net.toUri

sealed class RecordingOutputHandle : Closeable {
    abstract val displayPath: String
    abstract val outputStream: OutputStream

    data class Local(
        val document: DocumentFile,
        val documentUri: Uri,
        override val displayPath: String,
        override val outputStream: OutputStream
    ) : RecordingOutputHandle() {
        override fun close() {
            runCatching { outputStream.close() }
        }
    }

    /** Carpeta interna por RUTA (Android TV, ver [LocalStorageAccess]): archivo normal del sistema. */
    data class LocalFile(
        val file: java.io.File,
        override val displayPath: String,
        override val outputStream: OutputStream
    ) : RecordingOutputHandle() {
        override fun close() {
            runCatching { outputStream.close() }
        }
    }

    data class Smb(
        override val displayPath: String,
        override val outputStream: OutputStream,
        private val onClose: () -> Unit
    ) : RecordingOutputHandle() {
        override fun close() {
            runCatching { outputStream.close() }
            runCatching { onClose() }
        }
    }
}

class RecordingOutputFactory(
    private val context: Context,
    private val storageManager: RecordingStorageManager,
    private val smbClient: RecordingSmbClient
) {

    suspend fun create(
        config: AppConfig,
        fileName: String,
        mimeType: String
    ): Result<RecordingOutputHandle> {
        return when (config.recordingStorageType) {
            RecordingStorageType.INTERNAL -> createInternal(config, fileName, mimeType)
            RecordingStorageType.SMB -> createSmb(config, fileName)
        }
    }

    private fun createInternal(
        config: AppConfig,
        fileName: String,
        mimeType: String
    ): Result<RecordingOutputHandle> {
        storageManager.internalFolderFile(config)?.let { folder -> return createInternalFile(folder, fileName) }
        val root = storageManager.treeDocumentDirectory(config)
            ?: return Result.failure(IllegalStateException("Carpeta de grabación no disponible"))
        val existing = root.findFile(fileName)
        existing?.delete()
        val document = root.createFile(mimeType, fileName)
            ?: return Result.failure(IllegalStateException("No se pudo crear el archivo de grabación"))
        val stream = context.contentResolver.openOutputStream(document.uri, "w")
            ?: return Result.failure(IllegalStateException("No se pudo abrir el archivo de grabación"))
        val displayPath = "${document.name.orEmpty()} @ ${root.name.orEmpty()}"
        return Result.success(RecordingOutputHandle.Local(document, document.uri, displayPath, stream))
    }

    private fun createInternalFile(folder: java.io.File, fileName: String): Result<RecordingOutputHandle> = runCatching {
        if (!folder.isDirectory && !folder.mkdirs()) {
            throw IllegalStateException("Carpeta de grabación no disponible: ${folder.absolutePath}")
        }
        val file = java.io.File(folder, fileName)
        if (file.exists()) file.delete()
        val stream = java.io.FileOutputStream(file)
        // Mismo formato "archivo @ carpeta" que la vía SAF: RecordingEntityStorage lo reconoce como INTERNAL.
        RecordingOutputHandle.LocalFile(file, "${file.name} @ ${folder.name}", stream)
    }

    private suspend fun createSmb(
        config: AppConfig,
        fileName: String
    ): Result<RecordingOutputHandle> {
        val smbConfig = RecordingSmbConfig.from(config)
            ?: return Result.failure(IllegalStateException("Configuración SMB incompleta"))
        val folderPath = config.recordingSmbPath?.trim().orEmpty()
        return smbClient.openOutputFile(smbConfig, folderPath, fileName).map { opened ->
            RecordingOutputHandle.Smb(
                displayPath = opened.displayPath,
                outputStream = opened.outputStream,
                onClose = opened::close
            )
        }
    }

    suspend fun deleteRecordingFile(entity: ScheduledRecordingEntity, config: AppConfig) {
        val smbPath = RecordingEntityStorage.smbPath(entity)
        if (smbPath != null) {
            deleteSmbAtPath(smbPath, config)
            return
        }

        val outputUri = entity.outputUri?.trim().orEmpty()
        val outputPath = entity.outputPath?.trim().orEmpty()
        if (outputUri.isBlank() && outputPath.isBlank()) return

        when (RecordingEntityStorage.storageType(entity) ?: config.recordingStorageType) {
            RecordingStorageType.INTERNAL -> deleteInternal(entity, config)
            RecordingStorageType.SMB -> Unit
        }
    }

    private fun deleteInternal(entity: ScheduledRecordingEntity, config: AppConfig) {
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith("file://", ignoreCase = true) }
            ?.let { uriString ->
                val file = java.io.File(uriString.toUri().path.orEmpty())
                if (file.exists() && file.delete()) {
                    TramaLog.d(TAG, "Archivo interno eliminado: ${file.absolutePath}")
                }
                return
            }
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith("content://", ignoreCase = true) }
            ?.let { uriString ->
                DocumentFile.fromSingleUri(context, uriString.toUri())?.takeIf { it.exists() }?.let { doc ->
                    if (doc.delete()) {
                        TramaLog.d(TAG, "Archivo interno eliminado: $uriString")
                    }
                    return
                }
            }

        val fileName = fileNameFromDisplayPath(entity.outputPath) ?: return
        val root = storageManager.treeDocumentDirectory(config) ?: return
        findFileByName(root, fileName)?.let { doc ->
            if (doc.delete()) {
                TramaLog.d(TAG, "Archivo interno eliminado: $fileName")
            }
        }
    }

    private suspend fun deleteSmbAtPath(uncPath: String, config: AppConfig) {
        val parsed = RecordingSmbPathParser.parse(uncPath)
        if (parsed == null) {
            TramaLog.w(TAG, "Ruta SMB no válida para eliminar: $uncPath")
            return
        }

        val smbConfig = RecordingSmbConfig.forServer(config, parsed.host, parsed.share)
            ?: RecordingSmbConfig.from(config)
        if (smbConfig == null) {
            TramaLog.w(TAG, "Sin configuración SMB para eliminar: $uncPath")
            return
        }

        smbClient.deleteFileAtRelativePath(smbConfig, parsed.relativePathWithinShare).fold(
            onSuccess = {
                TramaLog.d(TAG, "Archivo SMB eliminado: ${parsed.relativePathWithinShare} @ ${parsed.host}/${parsed.share}")
            },
            onFailure = { error ->
                TramaLog.w(TAG, "No se pudo eliminar archivo SMB: ${error.message}")
            }
        )
    }

    private fun findFileByName(directory: DocumentFile, fileName: String): DocumentFile? {
        directory.findFile(fileName)?.takeIf { it.isFile }?.let { return it }
        directory.listFiles().forEach { entry ->
            if (!entry.isDirectory) return@forEach
            findFileByName(entry, fileName)?.let { return it }
        }
        return null
    }

    private fun fileNameFromDisplayPath(outputPath: String?): String? {
        val trimmed = outputPath?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val separatorIndex = trimmed.indexOf(" @ ")
        return if (separatorIndex > 0) {
            trimmed.substring(0, separatorIndex).trim()
        } else {
            trimmed.substringAfterLast('\\').substringAfterLast('/').trim().ifBlank { null }
        }
    }

    companion object {
        private const val TAG = "RecordingOutputFactory"
    }
}

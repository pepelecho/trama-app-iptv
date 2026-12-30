package com.trama.trama.recording

import android.content.Context
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType

object RecordingOutputVerifier {

    suspend fun hasBytes(
        context: Context,
        config: AppConfig,
        storageManager: RecordingStorageManager,
        playbackResolver: RecordingPlaybackResolver,
        smbClient: RecordingSmbClient,
        entity: ScheduledRecordingEntity
    ): Boolean {
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith("content://", ignoreCase = true) }
            ?.let { uriString ->
                val length = DocumentFile.fromSingleUri(context, uriString.toUri())?.length() ?: 0L
                if (length > 0L) return true
            }
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith("file://", ignoreCase = true) }
            ?.let { uriString ->
                // Carpeta interna por ruta (Android TV): el archivo se comprueba directamente.
                val file = java.io.File(uriString.toUri().path.orEmpty())
                return file.isFile && file.length() > 0L
            }

        return when (RecordingEntityStorage.storageType(entity)) {
            RecordingStorageType.INTERNAL -> {
                val fileName = playbackResolver.fileNameFromDisplayPath(entity.outputPath) ?: return false
                val root = storageManager.treeDocumentDirectory(config) ?: return false
                findFileLength(root, fileName) > 0L
            }
            RecordingStorageType.SMB -> {
                val smbPath = RecordingEntityStorage.smbPath(entity) ?: return false
                val parsed = RecordingSmbPathParser.parse(smbPath) ?: return false
                val smbConfig = RecordingSmbConfig.forServer(config, parsed.host, parsed.share)
                    ?: RecordingSmbConfig.from(config)
                    ?: return false
                smbClient.fileSizeAtRelativePath(smbConfig, parsed.relativePathWithinShare)
                    .getOrNull()
                    ?.let { it > 0L }
                    ?: false
            }
            null -> false
        }
    }

    private fun findFileLength(directory: DocumentFile, fileName: String): Long {
        directory.findFile(fileName)?.takeIf { it.isFile }?.length()?.takeIf { it > 0L }?.let { return it }
        directory.listFiles().forEach { entry ->
            if (!entry.isDirectory) return@forEach
            findFileLength(entry, fileName).takeIf { it > 0L }?.let { return it }
        }
        return 0L
    }
}

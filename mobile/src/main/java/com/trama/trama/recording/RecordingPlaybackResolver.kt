package com.trama.trama.recording

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.local.cache.CacheManager
import com.trama.trama.data.local.cache.CachePin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.core.net.toUri
import java.util.concurrent.ConcurrentHashMap

class RecordingPlaybackResolver(
    private val context: Context,
    private val configRepository: ConfigRepository,
    private val storageManager: RecordingStorageManager,
    private val smbClient: RecordingSmbClient,
    private val cacheManager: CacheManager? = null
) {

    private val playbackPins = ConcurrentHashMap<Long, CachePin>()

    suspend fun resolve(entity: ScheduledRecordingEntity): Result<String> = withContext(Dispatchers.IO) {
        if (entity.status != RecordingJobStatus.COMPLETED &&
            entity.status != RecordingJobStatus.RECORDING
        ) {
            return@withContext Result.failure(IllegalStateException("La grabación no está lista"))
        }
        if (entity.outputPath.isNullOrBlank() && entity.outputUri.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Archivo no disponible"))
        }

        entity.outputUri?.trim()?.takeIf { it.isNotBlank() }?.let { stored ->
            when {
                stored.startsWith("smb:", ignoreCase = true) ->
                    return@withContext resolveSmbUri(entity.id, stored.removePrefix("smb:"))
                stored.startsWith("file://", ignoreCase = true) -> {
                    val file = File(stored.toUri().path.orEmpty())
                    if (file.exists() && file.length() > 0L) {
                        // Solo se "pinnea" (y queda bajo el LRU del CacheManager) una copia que viva
                        // en la caché. Una grabación guardada por ruta en la carpeta interna elegida
                        // (Android TV) se reproduce directamente y NUNCA debe entrar en el LRU: el
                        // gestor de caché podría borrarla como si fuera una copia temporal.
                        val underCache = file.absolutePath.startsWith(context.cacheDir.absolutePath)
                        return@withContext Result.success(
                            if (underCache) retainPlaybackCache(entity.id, file) else localPlaybackUrl(file)
                        )
                    }
                }
                stored.startsWith("content://", ignoreCase = true) -> {
                    val config = configRepository.currentConfig()
                    return@withContext resolveInternal(entity, config)
                }
            }
        }

        val config = configRepository.currentConfig()
        when (RecordingEntityStorage.storageType(entity) ?: config.recordingStorageType) {
            RecordingStorageType.INTERNAL -> resolveInternal(entity, config)
            RecordingStorageType.SMB -> {
                val smbPath = RecordingEntityStorage.smbPath(entity)
                    ?: return@withContext Result.failure(IllegalStateException("Ruta de grabación no reconocida"))
                resolveSmbUri(entity.id, smbPath)
            }
        }
    }

    private fun resolveInternal(
        entity: ScheduledRecordingEntity,
        config: AppConfig
    ): Result<String> {
        val fileName = fileNameFromDisplayPath(entity.outputPath)
            ?: entity.outputUri?.let(::fileNameFromUri)
            ?: return Result.failure(IllegalStateException("Nombre de archivo no disponible"))

        val documentUri = resolveInternalDocumentUri(entity, config, fileName)
            ?: return Result.failure(IllegalStateException("Archivo de grabación no encontrado"))

        return materializeToCache(entity.id, documentUri, fileName)
    }

    private fun resolveInternalDocumentUri(
        entity: ScheduledRecordingEntity,
        config: AppConfig,
        fileName: String
    ): Uri? {
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith("content://", ignoreCase = true) }
            ?.let { return it.toUri() }

        val root = storageManager.treeDocumentDirectory(config) ?: return null
        findFileByName(root, fileName)?.uri?.let { return it }
        return null
    }

    private fun findFileByName(directory: DocumentFile, fileName: String): DocumentFile? {
        directory.findFile(fileName)?.takeIf { it.isFile }?.let { return it }
        directory.listFiles().forEach { entry ->
            if (!entry.isDirectory) return@forEach
            findFileByName(entry, fileName)?.let { return it }
        }
        return null
    }

    private fun materializeToCache(
        recordingId: Long,
        sourceUri: Uri,
        fileName: String
    ): Result<String> = runCatching {
        val cacheFile = cacheFileFor(recordingId, fileName)
        val sourceSize = readSourceSize(sourceUri)
        val cacheIsValid = cacheFile.exists() && cacheFile.length() > 0L &&
            (sourceSize <= 0L || cacheFile.length() == sourceSize)
        if (!cacheIsValid) {
            cacheFile.parentFile?.mkdirs()
            cacheManager?.pin(cacheFile)?.use {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    cacheFile.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("No se pudo leer la grabación")
            } ?: run {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    cacheFile.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("No se pudo leer la grabación")
            }
            if (!cacheFile.exists() || cacheFile.length() <= 0L) {
                throw IllegalStateException("No se pudo preparar la grabación para reproducir")
            }
            cacheManager?.onFileWritten(cacheFile)
        }
        TramaLog.d(TAG, "Reproducción local preparada: ${cacheFile.absolutePath}")
        retainPlaybackCache(recordingId, cacheFile)
    }

    private fun readSourceSize(sourceUri: Uri): Long {
        DocumentFile.fromSingleUri(context, sourceUri)?.length()?.takeIf { it > 0L }?.let { return it }
        context.contentResolver.query(sourceUri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (sizeIndex >= 0 && cursor.moveToFirst()) {
                    cursor.getLong(sizeIndex).takeIf { it > 0L }?.let { return it }
                }
            }
        return context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.use { descriptor ->
            descriptor.length.takeIf { it > 0L }
        } ?: 0L
    }

    private suspend fun resolveSmbUri(recordingId: Long, displayPath: String): Result<String> {
        val parsed = RecordingSmbPathParser.parse(displayPath)
            ?: return Result.failure(IllegalStateException("Ruta SMB no válida"))
        val config = configRepository.currentConfig()
        val smbConfig = RecordingSmbConfig.forServer(config, parsed.host, parsed.share)
            ?: RecordingSmbConfig.from(config)
            ?: return Result.failure(IllegalStateException("Configuración SMB incompleta"))

        val fileName = parsed.relativePathWithinShare.substringAfterLast('\\').ifBlank {
            parsed.relativePathWithinShare
        }
        return materializeSmbToCache(
            recordingId = recordingId,
            smbConfig = smbConfig,
            relativePath = parsed.relativePathWithinShare,
            fileName = fileName
        )
    }

    private suspend fun materializeSmbToCache(
        recordingId: Long,
        smbConfig: RecordingSmbConfig,
        relativePath: String,
        fileName: String
    ): Result<String> = runCatching {
        val cacheFile = cacheFileFor(recordingId, fileName)
        val sourceSize = smbClient.fileSizeAtRelativePath(smbConfig, relativePath).getOrNull() ?: 0L
        val cacheIsValid = cacheFile.exists() && cacheFile.length() > 0L &&
            (sourceSize <= 0L || cacheFile.length() == sourceSize)
        if (!cacheIsValid) {
            if (cacheFile.exists()) {
                cacheFile.delete()
                cacheManager?.onFileDeleted(cacheFile)
            }
            cacheManager?.pin(cacheFile)?.use {
                smbClient.copyFileAtRelativePathTo(smbConfig, relativePath, cacheFile).getOrThrow()
            } ?: smbClient.copyFileAtRelativePathTo(smbConfig, relativePath, cacheFile).getOrThrow()
            if (sourceSize > 0L && cacheFile.length() != sourceSize) {
                cacheFile.delete()
                cacheManager?.onFileDeleted(cacheFile)
                throw IllegalStateException("Copia SMB incompleta (${cacheFile.length()} / $sourceSize bytes)")
            }
            cacheManager?.onFileWritten(cacheFile)
        }
        TramaLog.d(TAG, "Reproducción SMB preparada: ${cacheFile.absolutePath} (${cacheFile.length()} bytes)")
        retainPlaybackCache(recordingId, cacheFile)
    }

    fun releasePlaybackPin(recordingId: Long) {
        playbackPins.remove(recordingId)?.close()
        // La copia deja de estar en uso -> vuelve a ser candidata LRU: comprobar presión (S3).
        cacheManager?.checkPressure()
    }

    /** `true` si esta grabación tiene una copia de reproducción pinneada (se está reproduciendo). */
    fun isPlaybackPinned(recordingId: Long): Boolean = playbackPins.containsKey(recordingId)

    private fun retainPlaybackCache(recordingId: Long, cacheFile: File): String {
        playbackPins.remove(recordingId)?.close()
        cacheManager?.pin(cacheFile)?.let { playbackPins[recordingId] = it }
        return localPlaybackUrl(cacheFile)
    }

    fun cacheFileFor(recordingId: Long, fileName: String): File {
        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return File(context.cacheDir, "recordings/recording_${recordingId}_$safeName")
    }

    fun fileNameFromDisplayPath(outputPath: String?): String? {
        val trimmed = outputPath?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val separatorIndex = trimmed.indexOf(" @ ")
        return if (separatorIndex > 0) {
            trimmed.substring(0, separatorIndex).trim()
        } else {
            trimmed.substringAfterLast('\\').substringAfterLast('/').trim().ifBlank { null }
        }
    }

    private fun fileNameFromUri(uriString: String): String? {
        val uri = uriString.toUri()
        return uri.lastPathSegment?.trim()?.ifBlank { null }
    }

    private fun localPlaybackUrl(file: File): String = "file://${file.absolutePath}"


    companion object {
        private const val TAG = "RecordingPlayback"
    }
}

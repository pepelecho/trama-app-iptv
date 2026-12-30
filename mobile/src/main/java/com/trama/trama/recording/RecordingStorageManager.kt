package com.trama.trama.recording

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.RecordingStorageType

class RecordingStorageManager(
    private val context: Context
) {

    fun evaluateAccess(config: AppConfig): RecordingStorageAccessStatus {
        return when (config.recordingStorageType) {
            RecordingStorageType.INTERNAL -> evaluateInternalAccess(config)
            RecordingStorageType.SMB -> evaluateSmbAccess(config)
        }
    }

    fun resolveTreeUri(config: AppConfig): Uri? =
        config.recordingStorageTreeUri?.trim()?.takeIf { it.isNotBlank() }?.let(Uri::parse)

    fun hasPersistedTreeAccess(treeUri: Uri?): Boolean {
        if (treeUri == null) return false
        val persisted = context.contentResolver.persistedUriPermissions
        return persisted.any { permission ->
            permission.uri == treeUri && permission.isWritePermission
        }
    }

    fun persistTreeUri(uri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
    }

    fun displayPath(config: AppConfig): String? {
        if (config.recordingStorageType == RecordingStorageType.SMB) {
            return smbDisplayPath(config)
        }
        internalFolderFile(config)?.let { return it.absolutePath }
        val treeUri = resolveTreeUri(config) ?: return null
        return DocumentFile.fromTreeUri(context, treeUri)?.name?.takeIf { it.isNotBlank() }
    }

    /**
     * Carpeta interna elegida por RUTA (`recordingInternalFolder`, la vía de Android TV donde no
     * hay selector de documentos del sistema; ver [LocalStorageAccess]). Tiene prioridad sobre el
     * árbol SAF. En móvil sigue siendo null.
     */
    fun internalFolderFile(config: AppConfig): java.io.File? =
        config.recordingInternalFolder?.trim()?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }

    fun treeDocumentDirectory(config: AppConfig): DocumentFile? {
        val treeUri = resolveTreeUri(config) ?: return null
        if (!hasPersistedTreeAccess(treeUri)) return null
        return DocumentFile.fromTreeUri(context, treeUri)
    }

    private fun evaluateInternalAccess(config: AppConfig): RecordingStorageAccessStatus {
        internalFolderFile(config)?.let { folder ->
            if (!LocalStorageAccess.hasAccess(context)) return RecordingStorageAccessStatus.PermissionDenied
            val usable = (folder.isDirectory || folder.mkdirs()) && folder.canWrite()
            return if (usable) RecordingStorageAccessStatus.Ready else RecordingStorageAccessStatus.AccessLost
        }

        if (RecordingStoragePermissionHelper.requiresRuntimePermission() &&
            !RecordingStoragePermissionHelper.hasPermission(context)
        ) {
            return RecordingStorageAccessStatus.PermissionDenied
        }

        val treeUri = resolveTreeUri(config) ?: return RecordingStorageAccessStatus.NotConfigured
        return when {
            !hasPersistedTreeAccess(treeUri) -> RecordingStorageAccessStatus.AccessLost
            treeDocumentDirectory(config) == null -> RecordingStorageAccessStatus.AccessLost
            else -> RecordingStorageAccessStatus.Ready
        }
    }

    private fun evaluateSmbAccess(config: AppConfig): RecordingStorageAccessStatus {
        val smbConfig = RecordingSmbConfig.from(config)
        return when {
            smbConfig == null -> RecordingStorageAccessStatus.NotConfigured
            !config.recordingSmbConnected -> RecordingStorageAccessStatus.NotConfigured
            else -> RecordingStorageAccessStatus.Ready
        }
    }

    private fun smbDisplayPath(config: AppConfig): String? {
        val smbConfig = RecordingSmbConfig.from(config) ?: return null
        val base = "\\\\${smbConfig.host}\\${smbConfig.share}"
        val path = config.recordingSmbPath?.trim().orEmpty()
        return if (path.isBlank()) base else "$base\\${path.replace('/', '\\')}"
    }
}

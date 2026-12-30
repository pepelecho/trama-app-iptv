package com.trama.trama.recording

import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.model.RecordingStorageType

object RecordingEntityStorage {

    fun storageType(entity: ScheduledRecordingEntity): RecordingStorageType? {
        entity.outputUri?.trim()?.takeIf { it.isNotBlank() }?.let { uri ->
            when {
                uri.startsWith(SMB_URI_PREFIX, ignoreCase = true) -> return RecordingStorageType.SMB
                uri.startsWith("content://", ignoreCase = true) -> return RecordingStorageType.INTERNAL
                uri.startsWith("file://", ignoreCase = true) -> return RecordingStorageType.INTERNAL
            }
        }
        entity.outputPath?.trim()?.takeIf { it.isNotBlank() }?.let { path ->
            when {
                path.startsWith("\\\\") -> return RecordingStorageType.SMB
                path.contains(INTERNAL_DISPLAY_SEPARATOR) -> return RecordingStorageType.INTERNAL
            }
        }
        return null
    }

    fun smbPath(entity: ScheduledRecordingEntity): String? {
        entity.outputUri
            ?.trim()
            ?.takeIf { it.startsWith(SMB_URI_PREFIX, ignoreCase = true) }
            ?.let { return it.substring(SMB_URI_PREFIX.length) }
        return entity.outputPath?.trim()?.takeIf { it.startsWith("\\\\") }
    }

    private const val SMB_URI_PREFIX = "smb:"
    private const val INTERNAL_DISPLAY_SEPARATOR = " @ "
}

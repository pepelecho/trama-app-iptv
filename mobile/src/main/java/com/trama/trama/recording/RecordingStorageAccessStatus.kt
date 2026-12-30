package com.trama.trama.recording

sealed class RecordingStorageAccessStatus {
    data object Ready : RecordingStorageAccessStatus()
    data object NotConfigured : RecordingStorageAccessStatus()
    data object PermissionDenied : RecordingStorageAccessStatus()
    data object AccessLost : RecordingStorageAccessStatus()
    data object Unsupported : RecordingStorageAccessStatus()
    data object NotificationPermissionDenied : RecordingStorageAccessStatus()
}

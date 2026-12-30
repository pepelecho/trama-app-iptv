package com.trama.trama.recording

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.ui.androidtv.options.TvOptionsConfirmDialog

object RecordingStorageAccessDialog {

    fun show(context: Context, status: RecordingStorageAccessStatus) {
        val messageRes = when (status) {
            RecordingStorageAccessStatus.PermissionDenied ->
                R.string.recording_storage_permission_settings_message
            RecordingStorageAccessStatus.NotConfigured ->
                R.string.recording_storage_not_configured_message
            RecordingStorageAccessStatus.AccessLost ->
                R.string.recording_storage_access_lost_message
            RecordingStorageAccessStatus.Unsupported ->
                R.string.recording_storage_unsupported_message
            RecordingStorageAccessStatus.NotificationPermissionDenied ->
                R.string.recording_notification_permission_message
            RecordingStorageAccessStatus.Ready -> return
        }

        val canOpenSettings = status == RecordingStorageAccessStatus.PermissionDenied ||
            status == RecordingStorageAccessStatus.NotificationPermissionDenied
        if (AppLocale.isTelevision(context)) {
            TvOptionsConfirmDialog.show(
                context = context,
                title = context.getString(R.string.recording_storage_unavailable_title),
                message = context.getString(messageRes),
                negativeLabel = context.getString(android.R.string.cancel),
                positiveLabel = context.getString(
                    if (canOpenSettings) R.string.recording_storage_open_settings else android.R.string.ok
                )
            ) {
                if (canOpenSettings) RecordingStoragePermissionHelper.openAppSettings(context)
            }
            return
        }

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.recording_storage_unavailable_title)
            .setMessage(messageRes)
            .setNegativeButton(android.R.string.cancel, null)

        if (status == RecordingStorageAccessStatus.PermissionDenied ||
            status == RecordingStorageAccessStatus.NotificationPermissionDenied
        ) {
            builder.setPositiveButton(R.string.recording_storage_open_settings) { _, _ ->
                RecordingStoragePermissionHelper.openAppSettings(context)
            }
        }

        builder.show()
    }
}

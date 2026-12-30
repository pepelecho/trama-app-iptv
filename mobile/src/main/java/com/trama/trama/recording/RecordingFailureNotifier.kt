package com.trama.trama.recording

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.trama.trama.R
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.data.repository.RecordingRepository
import com.trama.trama.ui.launch.RootActivityLaunch
import com.trama.trama.ui.navigation.MenuDestination

object RecordingFailureNotifier {

    private const val FAILURE_CHANNEL_ID = "recording_failures"

    fun ensureFailureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            FAILURE_CHANNEL_ID,
            context.getString(R.string.recording_failed_notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.recording_failed_notification_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyFailure(
        context: Context,
        recordingId: Long,
        title: String,
        message: String
    ) {
        ensureFailureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val contentIntent = PendingIntent.getActivity(
            context,
            (recordingId + 20_000).toInt(),
            RootActivityLaunch.intent(context).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(
                    RecordingAlarmContract.EXTRA_OPEN_MENU_DESTINATION,
                    MenuDestination.RECORDINGS.menuIndex
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, FAILURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()
        manager.notify(recordingId.toInt(), notification)
    }

    suspend fun markFailedAndNotify(
        context: Context,
        repository: RecordingRepository,
        entity: ScheduledRecordingEntity,
        message: String
    ) {
        if (entity.status == RecordingJobStatus.CANCELLED) return
        repository.update(
            entity.copy(status = RecordingJobStatus.FAILED)
        )
        notifyFailure(
            context = context,
            recordingId = entity.id,
            title = context.getString(R.string.recording_failed_notification_title),
            message = message
        )
    }

    fun channelUnavailableMessage(context: Context, entity: ScheduledRecordingEntity): String {
        val label = entity.name.ifBlank { entity.channelName }
        return context.getString(R.string.recording_failed_channel_unavailable, label)
    }

    fun genericFailureMessage(context: Context, entity: ScheduledRecordingEntity): String {
        val label = entity.name.ifBlank { entity.channelName }
        return context.getString(R.string.recording_failed_generic, label)
    }
}

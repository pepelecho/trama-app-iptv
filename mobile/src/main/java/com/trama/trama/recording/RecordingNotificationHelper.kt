package com.trama.trama.recording

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.trama.trama.R
import com.trama.trama.ui.launch.RootActivityLaunch
import com.trama.trama.ui.navigation.MenuDestination

object RecordingNotificationHelper {

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            RecordingAlarmContract.NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.recording_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.recording_notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildForegroundNotification(
        context: Context,
        recordingId: Long,
        channelName: String
    ): android.app.Notification {
        ensureChannel(context)

        val contentIntent = PendingIntent.getActivity(
            context,
            recordingId.toInt(),
            RootActivityLaunch.intent(context).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(
                    RecordingAlarmContract.EXTRA_OPEN_MENU_DESTINATION,
                    MenuDestination.RECORDINGS.menuIndex
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, RecordingService::class.java).apply {
            action = RecordingAlarmContract.ACTION_STOP
            putExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, recordingId)
        }
        val stopPendingIntent = PendingIntent.getService(
            context,
            (recordingId + 10_000).toInt(),
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, RecordingAlarmContract.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(context.getString(R.string.recording_notification_title))
            .setContentText(channelName)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                R.drawable.ic_record_red_fill,
                context.getString(R.string.recording_notification_stop),
                stopPendingIntent
            )
            .build()
    }
}

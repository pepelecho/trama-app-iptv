package com.trama.trama.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.ui.launch.RootActivityLaunch
import com.trama.trama.ui.player.model.PlayerChannelItem

object ReminderNotificationHelper {

    fun ensureChannel(context: Context) {

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(ReminderAlarmContract.NOTIFICATION_CHANNEL_ID) != null) {
            return
        }

        val channel = NotificationChannel(
            ReminderAlarmContract.NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.reminder_notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.reminder_notification_channel_description)
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun show(
        context: Context,
        itemKey: String,
        title: String,
        body: String,
        playbackChannel: PlayerChannelItem? = null,
        smallIconRes: Int = R.drawable.ic_bookmark_fill,
        /** Solo TV con "Despertar tras el modo de suspensión": el sistema lanza este aviso si concede USE_FULL_SCREEN_INTENT. */
        fullScreenIntent: PendingIntent? = null
    ) {
        ensureChannel(context.applicationContext)
        if (!canPostNotifications(context)) return

        val dismissIntent = dismissActionIntent(context, itemKey)
        val viewIntent = playbackChannel?.let { channel ->
            viewActivityPendingIntent(context, itemKey, channel)
        }
        val contentIntent = viewIntent ?: mainActivityPendingIntent(context, itemKey)

        val builder = NotificationCompat.Builder(
            context,
            ReminderAlarmContract.NOTIFICATION_CHANNEL_ID
        )
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setDefaults(Notification.DEFAULT_SOUND or Notification.DEFAULT_VIBRATE)
            .setContentIntent(contentIntent)
        if (fullScreenIntent != null) builder.setFullScreenIntent(fullScreenIntent, true)

        if (viewIntent != null) {
            builder.addAction(
                R.drawable.ic_play_circle,
                context.getString(R.string.reminder_action_view),
                viewIntent
            )
        }

        builder.addAction(
            R.drawable.ic_close,
            context.getString(R.string.reminder_action_dismiss),
            dismissIntent
        )

        try {
            NotificationManagerCompat.from(context).notify(
                ReminderAlarmContract.NOTIFICATION_TAG,
                itemKey.hashCode(),
                builder.build()
            )
        } catch (_: SecurityException) {
            // Permission revoked after the explicit check above.
        }
    }

    fun buildForegroundNotification(context: Context): Notification {
        ensureChannel(context.applicationContext)
        return NotificationCompat.Builder(context, ReminderAlarmContract.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bookmark_fill)
            .setContentTitle(context.getString(R.string.reminder_delivery_foreground_title))
            .setContentText(context.getString(R.string.reminder_delivery_foreground_body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    private fun viewActivityPendingIntent(
        context: Context,
        itemKey: String,
        channel: PlayerChannelItem
    ): PendingIntent {
        val intent = ReminderLaunchActivity.launchIntent(context.applicationContext, channel)
        return PendingIntent.getActivity(
            context,
            itemKey.hashCode() + 1,
            intent,
            pendingIntentFlags()
        )
    }

    private fun mainActivityPendingIntent(context: Context, itemKey: String): PendingIntent {
        // Pantalla principal de la plataforma (TvMainActivity en TV, MainActivity en móvil), con el
        // mismo intent que el launcher: ver RootActivityLaunch.
        val intent = RootActivityLaunch.intent(context).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            itemKey.hashCode() + 3,
            intent,
            pendingIntentFlags()
        )
    }

    private fun dismissActionIntent(context: Context, itemKey: String): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ReminderAlarmContract.ACTION_DISMISS
            putExtra(ReminderAlarmContract.EXTRA_ITEM_KEY, itemKey)
        }
        return PendingIntent.getBroadcast(
            context,
            itemKey.hashCode() + ReminderAlarmContract.DISMISS_REQUEST_CODE_OFFSET,
            intent,
            pendingIntentFlags()
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun pendingIntentFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
}

package com.trama.trama.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

class ReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val itemKey = intent.getStringExtra(ReminderAlarmContract.EXTRA_ITEM_KEY).orEmpty()
        if (itemKey.isBlank()) return

        when (action) {
            ReminderAlarmContract.ACTION_DISMISS -> dismissNotification(context, itemKey)
            ReminderAlarmContract.ACTION_VIEW -> launchFromIntent(context, intent)
        }
    }

    private fun dismissNotification(context: Context, itemKey: String) {
        NotificationManagerCompat.from(context).cancel(
            ReminderAlarmContract.NOTIFICATION_TAG,
            itemKey.hashCode()
        )
    }

    private fun launchFromIntent(context: Context, intent: Intent) {
        val channel = ReminderLaunchActivity.channelFromIntent(intent) ?: return
        val launchIntent = ReminderLaunchActivity.launchIntent(context.applicationContext, channel)
        context.applicationContext.startActivity(launchIntent)
    }
}

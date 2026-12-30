package com.trama.trama.reminders

object ReminderAlarmContract {
    const val ACTION_FIRE = "com.trama.trama.reminders.ACTION_FIRE"
    const val ACTION_DELIVER = "com.trama.trama.reminders.ACTION_DELIVER"
    const val ACTION_VIEW = "com.trama.trama.reminders.ACTION_VIEW"
    const val ACTION_DISMISS = "com.trama.trama.reminders.ACTION_DISMISS"

    const val EXTRA_ITEM_KEY = "item_key"
    const val EXTRA_TITLE = "title"
    const val EXTRA_BODY = "body"
    const val EXTRA_IS_BACKUP = "is_backup"
    const val EXTRA_STREAM_URL = "stream_url"
    const val EXTRA_CHANNEL_ID = "channel_id"
    const val EXTRA_CHANNEL_TITLE = "channel_title"
    const val EXTRA_PROGRAM_TITLE = "program_title"
    const val EXTRA_USER_AGENT = "user_agent"
    const val EXTRA_CHANNEL_LOGO_URL = "channel_logo_url"

    const val PREFS_NAME = "trama_reminder_alarms"
    const val KEY_SCHEDULED = "scheduled_item_keys"
    const val KEY_RELIABILITY_DISMISSED = "reliability_setup_dismissed"
    const val KEY_FIRST_LAUNCH_SETUP_PROMPTED = "first_launch_setup_prompted"
    const val KEY_FIRST_LAUNCH_SETUP_MIGRATED = "first_launch_setup_migrated"
    const val KEY_RELIABILITY_SETUP_IN_PROGRESS = "reliability_setup_in_progress"
    const val KEY_PENDING_SETUP_STEP = "pending_setup_step"
    const val KEY_OEM_AUTOSTART_OPENED = "oem_autostart_opened"

    const val BACKUP_REQUEST_CODE_OFFSET = 1_000_003
    const val DISMISS_REQUEST_CODE_OFFSET = 2
    const val DELIVERY_FOREGROUND_NOTIFICATION_ID = 9101

    const val NOTIFICATION_CHANNEL_ID = "trama_reminder_notifications"
    const val NOTIFICATION_TAG = "trama_reminder"
}

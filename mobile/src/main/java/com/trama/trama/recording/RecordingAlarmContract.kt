package com.trama.trama.recording

object RecordingAlarmContract {
    const val ACTION_START = "com.trama.trama.recording.ACTION_START"
    const val ACTION_STOP = "com.trama.trama.recording.ACTION_STOP"

    const val EXTRA_RECORDING_ID = "recording_id"

    const val PREFS_NAME = "trama_recording_alarms"
    const val KEY_SCHEDULED = "scheduled_recording_ids"

    const val NOTIFICATION_CHANNEL_ID = "trama_recording_notifications"
    const val FOREGROUND_NOTIFICATION_ID = 9201

    const val EXTRA_OPEN_MENU_DESTINATION = "open_menu_destination"
}

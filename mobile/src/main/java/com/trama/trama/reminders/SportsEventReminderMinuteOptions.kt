package com.trama.trama.reminders

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig

object SportsEventReminderMinuteOptions {

    const val MIN_MINUTES = 0
    const val MAX_MINUTES = 120
    const val DEFAULT_MINUTES = AppConfig.DEFAULT_EVENT_REMINDER_MINUTES

    fun labels(context: Context): List<String> =
        (MIN_MINUTES..MAX_MINUTES).map { minutes ->
            if (minutes == 0) {
                context.getString(R.string.reminder_minutes_at_start)
            } else {
                context.getString(R.string.reminder_minutes_format, minutes)
            }
        }

    fun indexOf(minutes: Int): Int = coerce(minutes) - MIN_MINUTES

    fun minutesAt(index: Int): Int =
        coerce(MIN_MINUTES + index.coerceIn(0, MAX_MINUTES - MIN_MINUTES))

    fun coerce(value: Int): Int = value.coerceIn(MIN_MINUTES, MAX_MINUTES)
}

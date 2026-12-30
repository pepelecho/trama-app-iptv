package com.trama.trama.reminders

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig

object ReminderMinuteOptions {

    val MINUTES: List<Int> = listOf(0, 1, 2, 5, 10, 15, 30, 60)

    fun labels(context: Context): List<String> = MINUTES.map { minutes ->
        if (minutes == 0) {
            context.getString(R.string.reminder_minutes_at_start)
        } else {
            context.getString(R.string.reminder_minutes_format, minutes)
        }
    }

    fun indexOf(minutes: Int): Int {
        val index = MINUTES.indexOf(coerce(minutes))
        return if (index >= 0) index else MINUTES.indexOf(AppConfig.DEFAULT_PROGRAM_REMINDER_MINUTES)
    }

    fun minutesAt(index: Int): Int =
        MINUTES.getOrElse(index) { AppConfig.DEFAULT_PROGRAM_REMINDER_MINUTES }

    fun coerce(value: Int): Int = if (value in MINUTES) value else minutesAt(indexOf(value))
}

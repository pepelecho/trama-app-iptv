package com.trama.trama.recording

import java.util.Calendar

object RecordingRepeatDays {
    const val MONDAY = 1 shl 0
    const val TUESDAY = 1 shl 1
    const val WEDNESDAY = 1 shl 2
    const val THURSDAY = 1 shl 3
    const val FRIDAY = 1 shl 4
    const val SATURDAY = 1 shl 5
    const val SUNDAY = 1 shl 6

    fun fromCalendarDay(dayOfWeek: Int): Int = when (dayOfWeek) {
        Calendar.MONDAY -> MONDAY
        Calendar.TUESDAY -> TUESDAY
        Calendar.WEDNESDAY -> WEDNESDAY
        Calendar.THURSDAY -> THURSDAY
        Calendar.FRIDAY -> FRIDAY
        Calendar.SATURDAY -> SATURDAY
        Calendar.SUNDAY -> SUNDAY
        else -> 0
    }

    fun nextOccurrenceAfter(
        afterEpochMs: Long,
        hourOfDay: Int,
        minute: Int,
        repeatMask: Int
    ): Long? {
        if (repeatMask == 0) return null
        val calendar = Calendar.getInstance().apply {
            timeInMillis = afterEpochMs
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, hourOfDay)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        repeat(14) {
            val dayBit = fromCalendarDay(calendar.get(Calendar.DAY_OF_WEEK))
            if (dayBit != 0 && repeatMask and dayBit != 0) {
                return calendar.timeInMillis
            }
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }
}

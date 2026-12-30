package com.trama.trama.reminders

import com.trama.trama.data.model.mylist.SportsListEntry
import com.trama.trama.data.model.mylist.TvListEntry

object ReminderTimingResolver {

    private const val MIN_LEAD_MS = 5_000L
    private const val MS_PER_MINUTE = 60_000L

    fun fireTimeForTv(entry: TvListEntry, leadMinutes: Int): Long =
        entry.startTime - leadMinutes.coerceAtLeast(0) * MS_PER_MINUTE

    fun fireTimeForSports(entry: SportsListEntry, leadMinutes: Int): Long? {
        val startMs = entry.startTimeMs?.takeIf { it > 0L }
            ?: SportsReminderTimeParser.parseStartTimeMs(entry.date, entry.hours)
            ?: return null
        return startMs - leadMinutes.coerceAtLeast(0) * MS_PER_MINUTE
    }

    fun isSchedulable(fireAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return fireAtMs - nowMs >= MIN_LEAD_MS
    }
}

@file:Suppress("DEPRECATION")

package com.trama.trama.reminders

import java.text.SimpleDateFormat
import java.util.Locale

object SportsReminderTimeParser {

    private val displayDateTimeFormat =
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "ES"))

    fun parseStartTimeMs(date: String, hours: String): Long? {
        val datePart = date.substringAfter("·", missingDelimiterValue = date).trim()
        if (datePart.isBlank() || hours.isBlank()) return null
        return runCatching {
            displayDateTimeFormat.parse("$datePart $hours")?.time
        }.getOrNull()
    }
}

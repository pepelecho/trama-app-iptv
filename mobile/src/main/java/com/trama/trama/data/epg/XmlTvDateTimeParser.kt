package com.trama.trama.data.epg

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

object XmlTvDateTimeParser {

    private val DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    fun parseToEpochMillis(value: String, timeShiftMinutes: Int = 0): Long? {
        val trimmed = value.trim()
        if (trimmed.length < 14) return null

        val dateTimePart = trimmed.substring(0, 14)
        val zoneOffset = parseZoneOffset(trimmed.substring(14).trim())

        return try {
            val local = LocalDateTime.parse(dateTimePart, DATE_TIME_FORMAT)
            var epoch = local.toInstant(zoneOffset).toEpochMilli()
            if (timeShiftMinutes != 0) {
                epoch += timeShiftMinutes * 60_000L
            }
            epoch
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun parseZoneOffset(raw: String): ZoneOffset {
        if (raw.isEmpty()) return ZoneOffset.UTC
        val normalized = raw.replace(" ", "")
        return runCatching { ZoneOffset.of(normalized) }.getOrDefault(ZoneOffset.UTC)
    }
}

package com.trama.trama.data.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class XmlTvDateTimeParserTest {

    @Test
    fun parseWithTimezoneOffset() {
        val epoch = XmlTvDateTimeParser.parseToEpochMillis("20260627070000 +0200")
        assertNotNull(epoch)

        val local = Instant.ofEpochMilli(epoch!!).atZone(ZoneId.of("Europe/Madrid"))
        assertEquals(2026, local.year)
        assertEquals(6, local.monthValue)
        assertEquals(27, local.dayOfMonth)
        assertEquals(7, local.hour)
        assertEquals(0, local.minute)
    }

    @Test
    fun applyTimeShiftMinutes() {
        val base = XmlTvDateTimeParser.parseToEpochMillis("20260627070000 +0000")!!
        val shifted = XmlTvDateTimeParser.parseToEpochMillis("20260627070000 +0000", timeShiftMinutes = 30)!!
        assertEquals(base + 30 * 60_000L, shifted)
    }
}

package com.trama.trama.data.epg

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class XmlTvParserWindowTest {

    @Test
    fun parse_skipsProgrammesOutsideRetentionWindowWithoutReadingBody() {
        val now = Instant.parse("2026-07-09T00:00:00Z")
        val oldStart = formatXmlTvTime(now.minusSeconds(10 * 24 * 3600))
        val oldStop = formatXmlTvTime(now.minusSeconds(9 * 24 * 3600))
        val futureStart = formatXmlTvTime(now.plusSeconds(10 * 24 * 3600))
        val futureStop = formatXmlTvTime(now.plusSeconds(10 * 24 * 3600 + 3600))
        val currentStart = formatXmlTvTime(now.minusSeconds(1800))
        val currentStop = formatXmlTvTime(now.plusSeconds(1800))

        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
                <channel id="ch1">
                    <display-name>Canal 1</display-name>
                </channel>
                <programme start="$oldStart" stop="$oldStop" channel="ch1">
                    <title>Programa antiguo</title>
                    <desc>Descripción muy larga que no debería cargarse</desc>
                </programme>
                <programme start="$futureStart" stop="$futureStop" channel="ch1">
                    <title>Programa lejano</title>
                    <desc>Otra descripción enorme descartada</desc>
                </programme>
                <programme start="$currentStart" stop="$currentStop" channel="ch1">
                    <title>En emisión</title>
                </programme>
            </tv>
        """.trimIndent()

        val options = XmlTvParseOptions(
            minEndTimeMillis = now.toEpochMilli() - 7 * 24 * 3_600_000L,
            maxStartTimeMillis = now.toEpochMilli() + 7 * 24 * 3_600_000L
        )
        val document = XmlTvParser.parse(
            ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            options = options
        )

        assertEquals(1, document.channels.size)
        assertEquals(1, document.programmes.size)
        assertEquals("En emisión", document.programmes.first().title)
    }

    private fun formatXmlTvTime(instant: Instant): String {
        val formatted = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        return "$formatted +0000"
    }
}

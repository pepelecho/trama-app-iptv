package com.trama.trama.data.epg

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertThrows
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class XmlTvParserTest {

    @Test
    fun parsePlainXml() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
                <channel id="La 1 HD">
                    <display-name>La 1</display-name>
                    <display-name>La 1.TV</display-name>
                    <display-name>La 1 SD</display-name>
                    <display-name>La 1 HD</display-name>
                    <display-name>La 1 FHD</display-name>
                    <icon src="https://example.com/la1.png"/>
                </channel>
                <programme start="20260101000000 +0000" stop="20260101010000 +0000" channel="la1.es">
                    <title>Telediario</title>
                    <desc>Información del día</desc>
                    <category>News</category>
                </programme>
            </tv>
        """.trimIndent()

        val document = XmlTvParser.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))

        assertEquals(1, document.channels.size)
        assertEquals("La 1 HD", document.channels[0].id)
        assertEquals(
            listOf("La 1", "La 1.TV", "La 1 SD", "La 1 HD", "La 1 FHD"),
            document.channels[0].displayNames
        )
        assertEquals(listOf("https://example.com/la1.png"), document.channels[0].iconUrls)

        assertEquals(1, document.programmes.size)
        assertEquals("la1.es", document.programmes[0].channelId)
        assertEquals("Telediario", document.programmes[0].title)
        assertEquals("Información del día", document.programmes[0].description)
        assertEquals(listOf("News"), document.programmes[0].categories)
    }

    @Test
    fun parseGzipXmlThroughLoaderStream() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
                <channel id="ch1">
                    <display-name>Canal 1</display-name>
                </channel>
            </tv>
        """.trimIndent()

        val gzBytes = gzip(xml)
        val document = XmlTvParser.parse(GZIPInputStream(ByteArrayInputStream(gzBytes)))

        assertEquals(1, document.channels.size)
        assertEquals("ch1", document.channels[0].id)
        assertEquals(listOf("Canal 1"), document.channels[0].displayNames)
    }

    @Test
    fun parseInvalidXmlThrowsEpgLoadException() {
        val invalid = "<<not valid xml"

        val error = assertThrows(EpgLoadException::class.java) {
            XmlTvParser.parse(ByteArrayInputStream(invalid.toByteArray(Charsets.UTF_8)))
        }

        assertEquals(EpgLoadException.INVALID_XML_MESSAGE, error.message)
    }

    private fun gzip(content: String): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(content.toByteArray(Charsets.UTF_8)) }
        return output.toByteArray()
    }
}

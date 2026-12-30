package com.trama.trama.data.epg

import com.trama.trama.data.epg.EpgRoomTestSupport.HOUR
import com.trama.trama.data.epg.EpgRoomTestSupport.NOW_MS
import com.trama.trama.data.epg.EpgRoomTestSupport.ProgrammeSpec
import com.trama.trama.data.epg.EpgRoomTestSupport.xmltv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

/**
 * Reestructuración de la guía, Etapa 1: modo streaming de [XmlTvParser]. Bajo Robolectric
 * porque `XmlPullParserFactory` es un stub en el `android.jar` de los tests JVM puros.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class XmlTvParserStreamTest {

    private fun stream(xml: String, options: XmlTvParseOptions = XmlTvParseOptions()) =
        XmlTvParser.stream(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), options = options)

    /** Cuenta los bytes que el parser ha pedido realmente al stream subyacente. */
    private class CountingStream(inner: InputStream) : FilterInputStream(inner) {
        var bytesRead = 0L
        override fun read(): Int = super.read().also { if (it >= 0) bytesRead++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) bytesRead += it }
    }

    @Test(timeout = 60_000)
    fun `un programa descartado y cortado falla en vez de quedarse en bucle`() {
        val xml = "<tv><programme start=\"20260101000000 +0000\" stop=\"20260101010000 +0000\" " +
            "channel=\"a\"><title>cort"
        val options = XmlTvParseOptions(minEndTimeMillis = Long.MAX_VALUE)

        assertThrows(EpgLoadException::class.java) { stream(xml, options).toList() }
    }

    @Test
    fun `entrega canales y programas en el orden del documento`() {
        val xml = xmltv(
            channels = listOf("a", "b"),
            programmes = listOf(
                ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "uno"),
                ProgrammeSpec("b", NOW_MS, NOW_MS + HOUR, "dos"),
                ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "tres")
            )
        )

        val events = stream(xml).toList()

        assertEquals(
            listOf("channel:a", "channel:b", "prog:uno", "prog:dos", "prog:tres"),
            events.map {
                when (it) {
                    is XmlTvEvent.Channel -> "channel:${it.channel.id}"
                    is XmlTvEvent.Programme -> "prog:${it.programme.title}"
                }
            }
        )
    }

    @Test
    fun `es realmente perezoso - el primer evento no obliga a leer el documento entero`() {
        val xml = xmltv(
            channels = listOf("a"),
            programmes = (0 until 5_000).map { i ->
                ProgrammeSpec("a", NOW_MS + i * HOUR, NOW_MS + (i + 1) * HOUR, "programa número $i")
            }
        )
        val bytes = xml.toByteArray(Charsets.UTF_8)
        val counting = CountingStream(ByteArrayInputStream(bytes))

        val first = XmlTvParser.stream(counting).first()

        assertTrue(first is XmlTvEvent.Channel)
        assertTrue(
            "leídos ${counting.bytesRead} de ${bytes.size} bytes para el primer evento",
            counting.bytesRead < bytes.size / 4
        )
    }

    @Test
    fun `stream y parse producen los mismos datos`() {
        val xml = xmltv(
            channels = listOf("a"),
            programmes = (0 until 1_200).map { i -> ProgrammeSpec("a", NOW_MS + i * HOUR, NOW_MS + (i + 1) * HOUR, "p$i") }
        )

        val viaParse = XmlTvParser.parse(ByteArrayInputStream(xml.toByteArray()))
        val viaStream = stream(xml).filterIsInstance<XmlTvEvent.Programme>().map { it.programme }.toList()

        assertEquals(viaParse.programmes, viaStream)
        assertEquals(1_200, viaStream.size)
        assertEquals(viaParse.channels, stream(xml).filterIsInstance<XmlTvEvent.Channel>().map { it.channel }.toList())
    }

    @Test
    fun `conserva nombres, iconos, descripción y categorías como parse`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
                <channel id="la1.es">
                    <display-name>La 1</display-name>
                    <display-name>La 1 HD</display-name>
                    <icon src="https://example.com/la1.png"/>
                </channel>
                <programme start="20260101000000 +0000" stop="20260101010000 +0000" channel="la1.es">
                    <title>Telediario</title>
                    <desc>Información del día</desc>
                    <category>News</category>
                </programme>
            </tv>
        """.trimIndent()

        val events = stream(xml).toList()

        val channel = (events[0] as XmlTvEvent.Channel).channel
        assertEquals(listOf("La 1", "La 1 HD"), channel.displayNames)
        assertEquals(listOf("https://example.com/la1.png"), channel.iconUrls)
        val programme = (events[1] as XmlTvEvent.Programme).programme
        assertEquals("Telediario", programme.title)
        assertEquals("Información del día", programme.description)
        assertEquals(listOf("News"), programme.categories)
    }

    @Test
    fun `respeta la ventana de retención sin entregar lo descartado`() {
        val options = XmlTvParseOptions(minEndTimeMillis = NOW_MS)
        val xml = xmltv(
            channels = listOf("a"),
            programmes = listOf(
                ProgrammeSpec("a", NOW_MS - 3 * HOUR, NOW_MS - 2 * HOUR, "caducado"),
                ProgrammeSpec("a", NOW_MS - HOUR, NOW_MS + HOUR, "vigente")
            )
        )

        val titles = stream(xml, options).filterIsInstance<XmlTvEvent.Programme>().map { it.programme.title }.toList()

        assertEquals(listOf("vigente"), titles)
    }

    @Test
    fun `un documento truncado lanza EpgLoadException al iterar tras entregar lo anterior`() {
        val full = xmltv(
            channels = listOf("a"),
            programmes = listOf(
                ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "completo"),
                ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "cortado")
            )
        )
        val truncated = full.substring(0, full.indexOf("<title>cortado") + "<title>cor".length)

        val delivered = mutableListOf<String>()
        assertThrows(EpgLoadException::class.java) {
            for (event in stream(truncated)) {
                if (event is XmlTvEvent.Programme) delivered += event.programme.title.orEmpty()
            }
        }
        assertEquals(listOf("completo"), delivered)
    }

    @Test
    fun `un documento roto en mitad de una etiqueta lanza EpgLoadException`() {
        assertThrows(EpgLoadException::class.java) {
            stream("""<tv><channel id="a"><display-name>x</display-name></chan""").toList()
        }
    }

    @Test
    fun `XML inválido lanza EpgLoadException con el mensaje estándar`() {
        val error = assertThrows(EpgLoadException::class.java) { stream("<<not valid xml").toList() }
        assertEquals(EpgLoadException.INVALID_XML_MESSAGE, error.message)
    }
}

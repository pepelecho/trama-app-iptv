package com.trama.trama.data.epg

import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvDocument
import com.trama.trama.data.model.epg.XmlTvProgramme
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset

object XmlTvParser {

    private const val TAG_CHANNEL = "channel"
    private const val TAG_PROGRAMME = "programme"
    private const val TAG_DISPLAY_NAME = "display-name"
    private const val TAG_ICON = "icon"
    private const val TAG_TITLE = "title"
    private const val TAG_DESC = "desc"
    private const val TAG_CATEGORY = "category"
    private const val ATTR_ID = "id"
    private const val ATTR_CHANNEL = "channel"
    private const val ATTR_START = "start"
    private const val ATTR_STOP = "stop"
    private const val ATTR_SRC = "src"

    /**
     * Documento completo en memoria. Construido ENCIMA de [stream] (misma lógica de parseo,
     * mismas excepciones): sigue existiendo para los llamadores que necesitan el documento
     * entero; la ingesta a Room no lo usa (ver `EpgIngestPipeline`).
     */
    fun parse(
        inputStream: InputStream,
        charset: Charset = Charsets.UTF_8,
        options: XmlTvParseOptions = XmlTvParseOptions()
    ): XmlTvDocument {
        val channels = ArrayList<XmlTvChannel>()
        val programmes = ArrayList<XmlTvProgramme>()
        for (event in stream(inputStream, charset, options)) {
            when (event) {
                is XmlTvEvent.Channel -> channels += event.channel
                is XmlTvEvent.Programme -> programmes += event.programme
            }
        }
        return XmlTvDocument(channels = channels, programmes = programmes)
    }

    /**
     * Reestructuración de la guía, Etapa 1: parseo REALMENTE en streaming. Devuelve una
     * [Sequence] perezosa que lee del pull parser a medida que se itera -- cada elemento se
     * entrega y se olvida, nunca se acumula la lista de programas. Un documento inválido o
     * truncado lanza [EpgLoadException] EN LA ITERACIÓN, después de haber entregado los
     * elementos anteriores (el consumidor decide qué hacer con lo ya recibido). Los fallos de
     * E/S del stream subyacente se propagan tal cual.
     *
     * La secuencia es de un solo uso (consume el stream); quien la crea sigue siendo el dueño
     * del [inputStream] y debe cerrarlo.
     */
    fun stream(
        inputStream: InputStream,
        charset: Charset = Charsets.UTF_8,
        options: XmlTvParseOptions = XmlTvParseOptions()
    ): Sequence<XmlTvEvent> = sequence {
        val parser = newPullParser()
        try {
            parser.setInput(InputStreamReader(inputStream, charset))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        TAG_CHANNEL -> yield(XmlTvEvent.Channel(parseChannel(parser)))
                        TAG_PROGRAMME -> {
                            parseOrSkipProgramme(parser, options)?.let { yield(XmlTvEvent.Programme(it)) }
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: XmlPullParserException) {
            throw EpgLoadException(EpgLoadException.INVALID_XML_MESSAGE, e)
        }
    }.constrainOnce()

    private fun parseChannel(parser: XmlPullParser): XmlTvChannel {
        val id = parser.getAttributeValue(null, ATTR_ID).orEmpty()
        val displayNames = ArrayList<String>()
        val iconUrls = ArrayList<String>()

        var eventType = nextInside(parser)
        while (!(eventType == XmlPullParser.END_TAG && parser.name == TAG_CHANNEL)) {
            if (eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    TAG_DISPLAY_NAME -> displayNames += readText(parser)
                    TAG_ICON -> parser.getAttributeValue(null, ATTR_SRC)
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { iconUrls += it }
                }
            }
            eventType = nextInside(parser)
        }

        return XmlTvChannel(
            id = id,
            displayNames = displayNames,
            iconUrls = iconUrls
        )
    }

    private fun parseOrSkipProgramme(
        parser: XmlPullParser,
        options: XmlTvParseOptions
    ): XmlTvProgramme? {
        val channelId = parser.getAttributeValue(null, ATTR_CHANNEL).orEmpty()
        val start = parser.getAttributeValue(null, ATTR_START).orEmpty()
        val stop = parser.getAttributeValue(null, ATTR_STOP).orEmpty()

        if (!isProgrammeInWindow(start, stop, options)) {
            skipCurrentElement(parser)
            return null
        }

        var title: String? = null
        var description: String? = null
        val categories = ArrayList<String>()

        var eventType = nextInside(parser)
        while (!(eventType == XmlPullParser.END_TAG && parser.name == TAG_PROGRAMME)) {
            if (eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    TAG_TITLE -> title = readText(parser)
                    TAG_DESC -> description = readText(parser)
                    TAG_CATEGORY -> categories += readText(parser)
                }
            }
            eventType = nextInside(parser)
        }

        return XmlTvProgramme(
            channelId = channelId,
            start = start,
            stop = stop,
            title = title,
            description = description,
            categories = categories
        )
    }

    private fun isProgrammeInWindow(
        start: String,
        stop: String,
        options: XmlTvParseOptions
    ): Boolean {
        if (!options.hasTimeWindow) return true

        val endMs = XmlTvDateTimeParser.parseToEpochMillis(stop, options.timeShiftMinutes)
        options.minEndTimeMillis?.let { minEnd ->
            if (endMs != null && endMs < minEnd) return false
        }

        val startMs = XmlTvDateTimeParser.parseToEpochMillis(start, options.timeShiftMinutes)
        options.maxStartTimeMillis?.let { maxStart ->
            if (startMs != null && startMs > maxStart) return false
        }

        return true
    }

    private fun skipCurrentElement(parser: XmlPullParser) {
        if (parser.eventType != XmlPullParser.START_TAG) return
        var depth = 1
        while (depth > 0) {
            when (nextInside(parser)) {
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.START_TAG -> depth++
            }
        }
    }

    /**
     * Avanza dentro de un elemento abierto. En un XML cortado el parser puede devolver
     * END_DOCUMENT una y otra vez sin lanzar nada: sin esta comprobación el bucle no terminaba.
     */
    private fun nextInside(parser: XmlPullParser): Int {
        val event = parser.next()
        if (event == XmlPullParser.END_DOCUMENT) throw XmlPullParserException("XMLTV truncado")
        return event
    }

    private fun readText(parser: XmlPullParser): String {
        if (parser.isEmptyElementTag) return ""
        return parser.nextText().trim()
    }

    private fun newPullParser(): XmlPullParser {
        return try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            factory.newPullParser()
        } catch (e: XmlPullParserException) {
            throw EpgLoadException("No se pudo inicializar el parser XMLTV", e)
        }
    }
}

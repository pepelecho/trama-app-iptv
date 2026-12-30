package com.trama.trama.data.epg

import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvProgramme

/**
 * Evento del modo streaming de [XmlTvParser.stream]: un elemento `<channel>` o `<programme>`
 * del documento, entregado en el orden en que aparece y sin acumular los anteriores. Es lo que
 * consume la ingesta por lotes (`EpgIngestPipeline`) para no materializar nunca el XMLTV entero.
 */
sealed class XmlTvEvent {
    data class Channel(val channel: XmlTvChannel) : XmlTvEvent()
    data class Programme(val programme: XmlTvProgramme) : XmlTvEvent()
}

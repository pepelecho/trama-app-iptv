package com.trama.trama.data.epg

import java.io.File
import java.io.InputStream

/**
 * Reestructuración de la guía, Etapa 1: lo único que la ingesta (`EpgIngestPipeline`) necesita
 * del mundo exterior -- dejar el XMLTV crudo en un fichero y volver a abrirlo. Es una interfaz
 * para poder probar el pipeline con documentos en memoria (sin red ni ficheros de origen); la
 * implementación de producción es [EpgLoaderPayloadFetcher].
 */
interface EpgPayloadFetcher {

    /** Descarga [source] a [target]; con [conditional] puede responder `NotModified`. Lanza [EpgLoadException]. */
    suspend fun fetch(
        source: String,
        userAgent: String?,
        target: File,
        conditional: EpgLoader.ConditionalHeaders?
    ): EpgLoader.DownloadOutcome

    /** Abre un payload descargado (detección de gzip por contenido incluida). */
    fun open(file: File): InputStream
}

class EpgLoaderPayloadFetcher(private val epgLoader: EpgLoader) : EpgPayloadFetcher {

    override suspend fun fetch(
        source: String,
        userAgent: String?,
        target: File,
        conditional: EpgLoader.ConditionalHeaders?
    ): EpgLoader.DownloadOutcome = epgLoader.downloadToFile(source, userAgent, target, conditional)

    override fun open(file: File): InputStream = epgLoader.openCachedStream(file)
}

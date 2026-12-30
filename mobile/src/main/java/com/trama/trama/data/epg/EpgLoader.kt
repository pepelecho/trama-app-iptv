package com.trama.trama.data.epg

import com.trama.trama.data.model.epg.XmlTvDocument
import com.trama.trama.core.util.HttpConnectionFactory
import com.trama.trama.core.util.PlaylistUrlHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

class EpgLoader(
    private val epgRoomMirror: EpgRoomMirror? = null
) {

    suspend fun load(
        source: String,
        userAgent: String? = null,
        options: XmlTvParseOptions = XmlTvParseOptions()
    ): XmlTvDocument = withContext(Dispatchers.IO) {
        val start = EpgMetrics.now()
        try {
            openXmlStream(source, userAgent).use { stream ->
                XmlTvParser.parse(stream, options = options).also { document ->
                    EpgMetrics.log(
                        "loadDirect", EpgMetrics.elapsedMs(start),
                        "channels" to document.channels.size,
                        "programmes" to document.programmes.size
                    )
                }
            }
        } catch (e: EpgLoadException) {
            throw e
        } catch (e: ZipException) {
            throw EpgLoadException(EpgLoadException.INVALID_XML_MESSAGE, e)
        }
    }

    /**
     * Descarga el EPG al disco y lo parsea desde ahí, evitando duplicar el payload en memoria.
     */
    suspend fun downloadAndParse(
        source: String,
        userAgent: String? = null,
        cacheFile: File,
        options: XmlTvParseOptions = XmlTvParseOptions()
    ): XmlTvDocument = withContext(Dispatchers.IO) {
        val temp = File(cacheFile.parentFile, "${cacheFile.name}.part")
        val sourceLabel = cacheFile.nameWithoutExtension
        try {
            val downloadStart = EpgMetrics.now()
            when {
                isLocalSource(source) -> {
                    val localFile = File(localPath(source))
                    if (!localFile.exists() || !localFile.canRead()) {
                        throw EpgLoadException("No se pudo leer el archivo EPG")
                    }
                    localFile.copyTo(temp, overwrite = true)
                }
                else -> downloadRawToFile(source, userAgent, temp)
            }
            EpgMetrics.log(
                "download", EpgMetrics.elapsedMs(downloadStart),
                "phase" to "download",
                "source" to sourceLabel,
                "bytes" to temp.length()
            )
            if (cacheFile.exists()) {
                cacheFile.delete()
            }
            if (!temp.renameTo(cacheFile)) {
                temp.copyTo(cacheFile, overwrite = true)
                temp.delete()
            }
            loadCachedPayload(cacheFile, options)
        } catch (e: EpgLoadException) {
            temp.delete()
            cacheFile.delete()
            throw e
        } catch (e: ZipException) {
            temp.delete()
            cacheFile.delete()
            throw EpgLoadException(EpgLoadException.INVALID_XML_MESSAGE, e)
        } catch (e: Exception) {
            temp.delete()
            cacheFile.delete()
            throw EpgLoadException("No se pudo descargar la guía EPG", e)
        }
    }

    /** Validadores HTTP del último payload promovido, para una petición condicional. */
    data class ConditionalHeaders(val etag: String?, val lastModified: String?) {
        val isEmpty: Boolean get() = etag.isNullOrBlank() && lastModified.isNullOrBlank()
    }

    /** Validadores que devolvió el servidor con el payload descargado (pueden faltar). */
    data class PayloadValidators(val etag: String?, val lastModified: String?)

    sealed class DownloadOutcome {
        data class Downloaded(val validators: PayloadValidators) : DownloadOutcome()
        object NotModified : DownloadOutcome()
    }

    /**
     * Reestructuración de la guía, Etapa 1: descarga (o copia, si el origen es local) el XMLTV
     * crudo a [target] SIN parsearlo -- el parseo en streaming lo hace la ingesta desde el
     * fichero (ver [openCachedStream]). Si [conditional] trae validadores, se envían como
     * `If-None-Match` / `If-Modified-Since` y un 304 devuelve [DownloadOutcome.NotModified] sin
     * escribir nada. Ante cualquier fallo, [target] se borra y se relanza como [EpgLoadException]
     * (con la causa original, para que el llamador distinga E/S reintentable de origen inválido).
     */
    suspend fun downloadToFile(
        source: String,
        userAgent: String? = null,
        target: File,
        conditional: ConditionalHeaders? = null
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        try {
            if (isLocalSource(source)) {
                val localFile = File(localPath(source))
                if (!localFile.exists() || !localFile.canRead()) {
                    throw EpgLoadException("No se pudo leer el archivo EPG")
                }
                localFile.copyTo(target, overwrite = true)
                DownloadOutcome.Downloaded(PayloadValidators(etag = null, lastModified = null))
            } else {
                downloadRawToFile(source, userAgent, target, conditional)
            }
        } catch (e: EpgLoadException) {
            target.delete()
            throw e
        } catch (e: Exception) {
            target.delete()
            throw EpgLoadException("No se pudo descargar la guía EPG", e)
        }
    }

    /** Abre un payload ya en disco detectando gzip por contenido (misma lógica que la caché). */
    fun openCachedStream(file: File): InputStream = openLocalStream(file.absolutePath)

    suspend fun loadCachedPayload(
        cacheFile: File,
        options: XmlTvParseOptions = XmlTvParseOptions()
    ): XmlTvDocument {
        if (!cacheFile.exists() || !cacheFile.canRead()) {
            throw EpgLoadException("No se pudo leer la guía EPG en caché")
        }
        val parseStart = EpgMetrics.now()
        return try {
            val document = openLocalStream(cacheFile.absolutePath).use { stream ->
                XmlTvParser.parse(stream, options = options)
            }
            EpgMetrics.log(
                "parse", EpgMetrics.elapsedMs(parseStart),
                "phase" to "parse",
                "source" to cacheFile.nameWithoutExtension,
                "channels" to document.channels.size,
                "programmes" to document.programmes.size
            )
            // Room es la única fuente de lectura (LEGACY_RETIREMENT_PLAN, Fase D): ya no hay un
            // segundo consumidor en memoria al que esto pudiera bloquear innecesariamente. Antes
            // mirrorAsync() se lanzaba y se ignoraba (resto de la fase de convivencia con el
            // sistema antiguo) -- eso dejaba que un llamador como TvEpgService.refreshDueSources()
            // señalara "EPG READY" (bump de indexRevisions) antes de que epg_channels/epg_aliases/
            // epg_programmes terminaran de escribirse, así que un matching podía ejecutarse contra
            // alias todavía no actualizados y esa resolución incorrecta quedaba persistida como
            // "fresca" (con el indexRevision nuevo) hasta el siguiente reindexado real. join() aquí
            // cierra esa ventana: quien recibe el documento ya tiene también el índice en Room.
            epgRoomMirror?.let { mirror ->
                cacheFile.nameWithoutExtension.toLongOrNull()?.let { sourceId ->
                    mirror.mirrorAsync(
                        sourceId,
                        document,
                        options.timeShiftMinutes,
                        options.minEndTimeMillis
                    ).join()
                }
            }
            document
        } catch (e: EpgLoadException) {
            throw e
        } catch (e: ZipException) {
            throw EpgLoadException(EpgLoadException.INVALID_XML_MESSAGE, e)
        }
    }

    private fun isLocalSource(source: String): Boolean {
        val trimmed = source.trim()
        return trimmed.startsWith("file://", ignoreCase = true) || trimmed.startsWith("/")
    }

    private fun localPath(source: String): String {
        val trimmed = source.trim()
        return if (trimmed.startsWith("file://", ignoreCase = true)) {
            trimmed.removePrefix("file://")
        } else {
            trimmed
        }
    }

    private fun downloadRawToFile(
        source: String,
        userAgent: String?,
        dest: File,
        conditional: ConditionalHeaders? = null
    ): DownloadOutcome {
        val trimmed = source.trim()
        if (!PlaylistUrlHelper.isValidServerUrl(trimmed)) {
            throw EpgLoadException("Origen EPG no soportado: $source")
        }
        val url = PlaylistUrlHelper.normalizeHttpUrl(trimmed)
        val connection = openConnection(url, userAgent)
        val sentConditional = conditional != null && !conditional.isEmpty
        if (sentConditional) {
            conditional!!.etag?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("If-None-Match", it) }
            conditional.lastModified?.takeIf { it.isNotBlank() }
                ?.let { connection.setRequestProperty("If-Modified-Since", it) }
        }
        try {
            val responseCode = connection.responseCode
            HttpConnectionFactory.noteDestination("epg", url, connection, responseCode)
            if (sentConditional && responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return DownloadOutcome.NotModified
            }
            if (responseCode !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
                throw EpgLoadException("No se pudo descargar la guía EPG ($responseCode)")
            }
            val stream = connection.inputStream
                ?: throw EpgLoadException("Respuesta EPG vacía")
            stream.use { input ->
                dest.outputStream().use { output ->
                    input.copyTo(output, bufferSize = DOWNLOAD_BUFFER_SIZE)
                }
            }
            return DownloadOutcome.Downloaded(
                PayloadValidators(
                    etag = connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() },
                    lastModified = connection.getHeaderField("Last-Modified")?.takeIf { it.isNotBlank() }
                )
            )
        } catch (e: EpgLoadException) {
            throw e
        } catch (e: Exception) {
            throw EpgLoadException("No se pudo descargar la guía EPG", e)
        } finally {
            connection.disconnect()
        }
    }

    private fun openXmlStream(source: String, userAgent: String? = null): InputStream {
        val trimmed = source.trim()
        return when {
            trimmed.startsWith("file://", ignoreCase = true) ->
                openLocalStream(trimmed.removePrefix("file://"))

            trimmed.startsWith("/") ->
                openLocalStream(trimmed)

            else -> {
                if (!PlaylistUrlHelper.isValidServerUrl(trimmed)) {
                    throw EpgLoadException("Origen EPG no soportado: $source")
                }
                downloadXmlStream(PlaylistUrlHelper.normalizeHttpUrl(trimmed), userAgent)
            }
        }
    }

    private fun openLocalStream(path: String): InputStream {
        val file = File(path)
        if (!file.exists() || !file.canRead()) {
            throw EpgLoadException("No se pudo leer el archivo EPG")
        }
        val buffered = BufferedInputStream(file.inputStream())
        val format = detectFormatFromStream(buffered, contentType = null)
        return wrapForFormat(buffered, format)
    }

    private fun detectFormatFromStream(
        buffered: BufferedInputStream,
        contentType: String?
    ): EpgFormat {
        buffered.mark(PEEK_BUFFER_SIZE)
        val header = ByteArray(PEEK_BUFFER_SIZE)
        val read = buffered.read(header)
        buffered.reset()
        return EpgFormat.detect(contentType, header, read)
    }

    private fun downloadXmlStream(url: String, userAgent: String?): InputStream {
        val connection = openConnection(url, userAgent)
        return try {
            val responseCode = connection.responseCode
            if (responseCode !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
                throw EpgLoadException("No se pudo descargar la guía EPG ($responseCode)")
            }

            val stream = connection.inputStream
                ?: throw EpgLoadException("Respuesta EPG vacía")

            val buffered = BufferedInputStream(stream)
            val format = detectFormatFromStream(buffered, connection.contentType)

            EpgInputStream(
                stream = wrapForFormat(buffered, format),
                onClose = { connection.disconnect() }
            )
        } catch (e: EpgLoadException) {
            connection.disconnect()
            throw e
        } catch (e: Exception) {
            connection.disconnect()
            throw EpgLoadException("No se pudo descargar la guía EPG", e)
        }
    }

    private fun openConnection(url: String, userAgent: String?): HttpURLConnection =
        HttpConnectionFactory.openGetConnection(
            url, userAgent, accept = "application/xml,text/xml,application/gzip,*/*"
        )

    private fun wrapForFormat(stream: InputStream, format: EpgFormat): InputStream {
        return when (format) {
            EpgFormat.XML -> stream
            EpgFormat.GZIP_XML -> GZIPInputStream(stream)
        }
    }

    private class EpgInputStream(
        private val stream: InputStream,
        private val onClose: () -> Unit
    ) : InputStream() {

        private var closed = false

        override fun read(): Int = stream.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int = stream.read(b, off, len)

        override fun close() {
            if (closed) return
            closed = true
            runCatching { stream.close() }
            onClose()
        }
    }

    companion object {
        private const val PEEK_BUFFER_SIZE = 256
        private const val HTTP_SUCCESS_MIN = 200
        private const val HTTP_SUCCESS_MAX = 299
        private const val DOWNLOAD_BUFFER_SIZE = 8192
    }
}

class EpgLoadException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    companion object {
        const val INVALID_XML_MESSAGE = "No se pudo interpretar la guía EPG"
    }
}

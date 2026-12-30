package com.trama.trama.data.analysis

import com.trama.trama.core.util.HttpConnectionFactory
import com.trama.trama.core.util.PlaylistUrlHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.nio.charset.Charset

class M3ULoader {

    suspend fun validateHeader(source: String, userAgent: String? = null) {
        withContext(Dispatchers.IO) {
            val firstLine = readFirstContentLine(source.trim(), userAgent)
            if (!M3UParser.isM3uHeaderLine(firstLine)) {
                throw M3ULoadException(INVALID_M3U_HEADER_MESSAGE)
            }
        }
    }

    suspend fun parse(
        source: String,
        userAgent: String? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
        onEntry: (M3URawEntry) -> Unit
    ) = withContext(Dispatchers.IO) {
        val trimmed = source.trim()
        when {
            trimmed.startsWith("file://", ignoreCase = true) ->
                parseLocal(trimmed.removePrefix("file://"), onProgress, onEntry)

            trimmed.startsWith("/") ->
                parseLocal(trimmed, onProgress, onEntry)

            else -> {
                if (!PlaylistUrlHelper.isValidServerUrl(trimmed)) {
                    throw M3ULoadException("Origen M3U no soportado: $source")
                }
                downloadAndParse(PlaylistUrlHelper.normalizeHttpUrl(trimmed), userAgent, onProgress, onEntry)
            }
        }
    }

    private fun downloadAndParse(
        url: String,
        userAgent: String?,
        onProgress: ((Int, Int) -> Unit)?,
        onEntry: (M3URawEntry) -> Unit
    ) {
        val connection = openConnection(url, userAgent)
        try {
            val responseCode = connection.responseCode
            HttpConnectionFactory.noteDestination("playlist", url, connection, responseCode)
            if (responseCode !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
                throw M3ULoadException("No se pudo descargar la lista M3U ($responseCode)")
            }

            val stream = connection.inputStream
                ?: throw M3ULoadException("Respuesta M3U vacía")

            BufferedReader(
                InputStreamReader(stream, charsetFrom(connection)),
                READ_BUFFER_SIZE
            ).use { reader ->
                val firstLine = readFirstNonEmptyLine(reader)
                if (!M3UParser.isM3uHeaderLine(firstLine)) {
                    throw M3ULoadException(INVALID_M3U_HEADER_MESSAGE)
                }
                val lines = sequenceOf(firstLine) + reader.lineSequence()
                M3UParser.parse(lines, onProgress, onEntry)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String, userAgent: String?): HttpURLConnection =
        HttpConnectionFactory.openGetConnection(url, userAgent, accept = "*/*")

    private fun charsetFrom(connection: HttpURLConnection): Charset {
        val contentType = connection.contentType ?: return Charsets.UTF_8
        val charsetName = contentType
            .substringAfter("charset=", missingDelimiterValue = "")
            .substringBefore(';')
            .trim()
            .ifEmpty { return Charsets.UTF_8 }

        return runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
    }

    private fun parseLocal(
        path: String,
        onProgress: ((Int, Int) -> Unit)?,
        onEntry: (M3URawEntry) -> Unit
    ) {
        val file = File(path)
        if (!file.exists() || !file.canRead()) {
            throw M3ULoadException("No se pudo leer el archivo M3U")
        }
        BufferedReader(
            InputStreamReader(file.inputStream(), Charsets.UTF_8),
            READ_BUFFER_SIZE
        ).use { reader ->
            val firstLine = readFirstNonEmptyLine(reader)
            if (!M3UParser.isM3uHeaderLine(firstLine)) {
                throw M3ULoadException(INVALID_M3U_HEADER_MESSAGE)
            }
            val lines = sequenceOf(firstLine) + reader.lineSequence()
            M3UParser.parse(lines, onProgress, onEntry)
        }
    }

    private fun readFirstContentLine(source: String, userAgent: String?): String {
        return when {
            source.startsWith("file://", ignoreCase = true) ->
                readFirstLineFromFile(source.removePrefix("file://"))

            source.startsWith("/") ->
                readFirstLineFromFile(source)

            else -> {
                if (!PlaylistUrlHelper.isValidServerUrl(source)) {
                    throw M3ULoadException("Origen M3U no soportado: $source")
                }
                readFirstLineFromUrl(PlaylistUrlHelper.normalizeHttpUrl(source), userAgent)
            }
        }
    }

    private fun readFirstLineFromFile(path: String): String {
        val file = File(path)
        if (!file.exists() || !file.canRead()) {
            throw M3ULoadException("No se pudo leer el archivo M3U")
        }
        return BufferedReader(
            InputStreamReader(file.inputStream(), Charsets.UTF_8),
            READ_BUFFER_SIZE
        ).use(::readFirstNonEmptyLine)
    }

    private fun readFirstLineFromUrl(url: String, userAgent: String?): String {
        val connection = openConnection(url, userAgent)
        return try {
            val responseCode = connection.responseCode
            if (responseCode !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
                throw M3ULoadException("No se pudo descargar la lista M3U ($responseCode)")
            }
            val stream = connection.inputStream
                ?: throw M3ULoadException("Respuesta M3U vacía")
            BufferedReader(
                InputStreamReader(stream, charsetFrom(connection)),
                READ_BUFFER_SIZE
            ).use(::readFirstNonEmptyLine)
        } finally {
            connection.disconnect()
        }
    }

    private fun readFirstNonEmptyLine(reader: BufferedReader): String {
        while (true) {
            val line = reader.readLine()
                ?: throw M3ULoadException("El archivo M3U está vacío")
            if (line.isNotBlank()) return line
        }
    }

    class M3ULoadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    companion object {
        private const val READ_BUFFER_SIZE = 8192
        private const val HTTP_SUCCESS_MIN = 200
        private const val HTTP_SUCCESS_MAX = 299
        private const val INVALID_M3U_HEADER_MESSAGE =
            "El enlace no contiene un archivo M3U válido (#EXTM3U)"
    }
}

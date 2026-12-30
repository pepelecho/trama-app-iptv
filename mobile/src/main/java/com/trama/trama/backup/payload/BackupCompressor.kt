package com.trama.trama.backup.payload

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Deflate puro, sin contenedor ZIP: no hay entradas de archivo, así que no existe superficie de
 * zip-slip. [decompress] aplica [maxUncompressedSize] de forma incremental, chunk a chunk, antes
 * de que llegue a existir en memoria más que ese límite — protege de un payload ya autenticado por
 * AES-GCM pero corrupto/mal formado (bug de una versión futura, etc.) que produjera un tamaño
 * descomprimido desproporcionado.
 */
object BackupCompressor {

    private const val CHUNK_SIZE = 8192

    fun compress(data: ByteArray): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(data)
            deflater.finish()
            val output = ByteArrayOutputStream(data.size)
            val buffer = ByteArray(CHUNK_SIZE)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        } finally {
            deflater.end()
        }
    }

    fun decompress(data: ByteArray, maxUncompressedSize: Int): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val output = ByteArrayOutputStream(minOf(data.size * 4, maxUncompressedSize))
            val buffer = ByteArray(CHUNK_SIZE)
            while (!inflater.finished()) {
                val count = try {
                    inflater.inflate(buffer)
                } catch (e: DataFormatException) {
                    throw BackupDecompressionException("Corrupt compressed data: ${e.message}")
                }
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw BackupDecompressionException("Truncated or corrupt compressed data")
                }
                output.write(buffer, 0, count)
                if (output.size() > maxUncompressedSize) {
                    throw BackupDecompressionException(
                        "Decompressed payload exceeds limit of $maxUncompressedSize bytes"
                    )
                }
            }
            return output.toByteArray()
        } finally {
            inflater.end()
        }
    }
}

class BackupDecompressionException(message: String) : Exception(message)

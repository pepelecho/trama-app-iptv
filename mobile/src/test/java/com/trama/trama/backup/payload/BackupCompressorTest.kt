package com.trama.trama.backup.payload

import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCompressorTest {

    @Test
    fun decompressReversesCompressForArbitraryData() {
        val data = ByteArray(50_000).also(SecureRandom()::nextBytes)

        val compressed = BackupCompressor.compress(data)
        val decompressed = BackupCompressor.decompress(compressed, maxUncompressedSize = data.size)

        assertArrayEquals(data, decompressed)
    }

    @Test
    fun emptyInputRoundTrips() {
        val compressed = BackupCompressor.compress(ByteArray(0))

        assertArrayEquals(ByteArray(0), BackupCompressor.decompress(compressed, maxUncompressedSize = 10))
    }

    @Test
    fun repetitiveDataCompressesSmaller() {
        val data = "trama".repeat(10_000).toByteArray()

        val compressed = BackupCompressor.compress(data)

        assertTrue(compressed.size < data.size)
    }

    @Test
    fun decompressRejectsPayloadOverLimit() {
        val data = "x".repeat(10_000).toByteArray()
        val compressed = BackupCompressor.compress(data)

        assertThrows(BackupDecompressionException::class.java) {
            BackupCompressor.decompress(compressed, maxUncompressedSize = 100)
        }
    }

    @Test
    fun decompressRejectsGarbageInput() {
        // Semilla fija: unos bytes concretos que no forman un stream deflate válido, no una
        // propiedad probabilística de datos aleatorios.
        val garbage = ByteArray(64).also(java.util.Random(42)::nextBytes)

        assertThrows(BackupDecompressionException::class.java) {
            BackupCompressor.decompress(garbage, maxUncompressedSize = 1_000_000)
        }
    }

    @Test
    fun decompressRejectsTruncatedInput() {
        val compressed = BackupCompressor.compress("trama".repeat(1000).toByteArray())
        val truncated = compressed.copyOfRange(0, compressed.size / 2)

        assertThrows(BackupDecompressionException::class.java) {
            BackupCompressor.decompress(truncated, maxUncompressedSize = 1_000_000)
        }
    }
}

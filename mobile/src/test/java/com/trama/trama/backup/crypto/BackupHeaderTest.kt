package com.trama.trama.backup.crypto

import com.trama.trama.backup.format.BackupFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupHeaderTest {

    @Test
    fun parseReversesToBytes() {
        val header = BackupHeader(formatVersion = 1, algorithmId = 1, keyVersion = 3)

        val parsed = BackupHeader.parse(header.toBytes())

        assertEquals(header, parsed)
    }

    @Test
    fun currentUsesFormatConstants() {
        val header = BackupHeader.current(keyVersion = 5)

        assertEquals(BackupFormat.FORMAT_VERSION, header.formatVersion)
        assertEquals(BackupFormat.ALGORITHM_AES_256_GCM, header.algorithmId)
        assertEquals(5.toByte(), header.keyVersion)
    }

    @Test
    fun toBytesHasExactHeaderLength() {
        val header = BackupHeader.current(keyVersion = 1)

        assertEquals(BackupFormat.HEADER_LENGTH, header.toBytes().size)
    }

    @Test
    fun parseRejectsWrongMagic() {
        val corrupted = BackupHeader.current(keyVersion = 1).toBytes()
        corrupted[0] = corrupted[0].inc()

        assertThrows(IllegalArgumentException::class.java) {
            BackupHeader.parse(corrupted)
        }
    }

    @Test
    fun parseRejectsWrongLength() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupHeader.parse(ByteArray(3))
        }
    }
}

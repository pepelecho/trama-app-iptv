package com.trama.trama.backup.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupKeyProviderTest {

    @Test
    fun currentKeyIs256Bits() {
        assertEquals(32, BackupKeyProvider.currentKey().size)
    }

    @Test
    fun currentKeyMatchesCurrentKeyVersion() {
        assertArrayEquals(
            BackupKeyProvider.currentKey(),
            BackupKeyProvider.keyFor(BackupKeyProvider.CURRENT_KEY_VERSION)
        )
    }

    @Test
    fun unknownKeyVersionThrows() {
        assertThrows(BackupKeyNotFoundException::class.java) {
            BackupKeyProvider.keyFor(99)
        }
    }
}

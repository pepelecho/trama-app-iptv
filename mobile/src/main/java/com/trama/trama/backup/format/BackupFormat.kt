package com.trama.trama.backup.format

/**
 * Constantes del contenedor binario `.trama`: `header.bin` (magic + formatVersion + algorithmId +
 * keyVersion, usado también como AAD de AES-GCM) seguido de `payload.bin` (nonce + ciphertext + tag).
 * Ver diseño de arquitectura de Backup y Restauración acordado antes de esta fase.
 */
object BackupFormat {

    /** "TRMA" en ASCII. */
    val MAGIC: ByteArray = byteArrayOf(0x54, 0x52, 0x4D, 0x41)

    const val FORMAT_VERSION: Byte = 1

    const val ALGORITHM_AES_256_GCM: Byte = 1

    const val MAGIC_LENGTH: Int = 4

    /** Longitud del header en bytes: magic(4) + formatVersion(1) + algorithmId(1) + keyVersion(1). */
    const val HEADER_LENGTH: Int = MAGIC_LENGTH + 3
}

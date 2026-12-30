package com.trama.trama.backup.crypto

import com.trama.trama.backup.format.BackupFormat

/**
 * Los únicos bytes de un `.trama` que quedan en claro: identifican el archivo lo justo para saber
 * si es un backup de Trama y con qué clave/algoritmo intentar descifrarlo. Se usan también como AAD
 * (Additional Authenticated Data) de [AesGcmCodec], así que modificar cualquiera de estos campos
 * invalida igualmente la verificación, aunque no viajen cifrados.
 */
data class BackupHeader(
    val formatVersion: Byte,
    val algorithmId: Byte,
    val keyVersion: Byte
) {
    fun toBytes(): ByteArray =
        BackupFormat.MAGIC + byteArrayOf(formatVersion, algorithmId, keyVersion)

    companion object {
        fun current(keyVersion: Byte = BackupKeyProvider.CURRENT_KEY_VERSION): BackupHeader =
            BackupHeader(
                formatVersion = BackupFormat.FORMAT_VERSION,
                algorithmId = BackupFormat.ALGORITHM_AES_256_GCM,
                keyVersion = keyVersion
            )

        fun parse(bytes: ByteArray): BackupHeader {
            require(bytes.size == BackupFormat.HEADER_LENGTH) {
                "Invalid header length: expected ${BackupFormat.HEADER_LENGTH}, got ${bytes.size}"
            }
            val magic = bytes.copyOfRange(0, BackupFormat.MAGIC_LENGTH)
            require(magic.contentEquals(BackupFormat.MAGIC)) { "Not a Trama backup file" }
            return BackupHeader(
                formatVersion = bytes[BackupFormat.MAGIC_LENGTH],
                algorithmId = bytes[BackupFormat.MAGIC_LENGTH + 1],
                keyVersion = bytes[BackupFormat.MAGIC_LENGTH + 2]
            )
        }
    }
}

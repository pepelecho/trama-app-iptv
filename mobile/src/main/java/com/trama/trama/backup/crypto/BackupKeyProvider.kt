package com.trama.trama.backup.crypto

/**
 * Clave maestra AES-256 embebida en la app, igual en todas las instalaciones de Trama.
 *
 * No es un secreto por usuario: es la única base posible para cifrar/verificar un backup portable
 * que se restaura sin contraseña en cualquier dispositivo, sin depender de un servidor propio.
 * Protege frente a modificación y lectura casuales (cualquiera sin una copia genuina de la app no
 * puede generar un tag válido ni leer el contenido). No protege frente a alguien que decompile el
 * APK y extraiga esta clave — ningún esquema sin contraseña de usuario ni servidor puede evitar
 * eso, y prometer lo contrario sería falso. La mitigación real de ese caso es minificar/ofuscar el
 * build de `release` (pendiente, ver nota de la Fase 2), no repartir la clave en más sitios.
 *
 * [CURRENT_KEY_VERSION] identifica qué entrada de [KEYS] se usó para un backup dado (va en el
 * header, en claro). Permite rotar la clave en una futura versión de la app sin perder la
 * capacidad de restaurar backups antiguos.
 */
object BackupKeyProvider {

    const val CURRENT_KEY_VERSION: Byte = 1

    private val KEYS: Map<Byte, ByteArray> = mapOf(
        CURRENT_KEY_VERSION to byteArrayOf(
            0x86.toByte(), 0xc5.toByte(), 0xb0.toByte(), 0xc3.toByte(),
            0xe4.toByte(), 0xb5.toByte(), 0xf8.toByte(), 0x97.toByte(),
            0x10.toByte(), 0x10.toByte(), 0xae.toByte(), 0xbb.toByte(),
            0x62.toByte(), 0x6f.toByte(), 0x39.toByte(), 0xb9.toByte(),
            0xc6.toByte(), 0x6b.toByte(), 0x59.toByte(), 0x32.toByte(),
            0xf9.toByte(), 0x66.toByte(), 0xd5.toByte(), 0x66.toByte(),
            0x39.toByte(), 0x56.toByte(), 0x85.toByte(), 0x8f.toByte(),
            0xa0.toByte(), 0xfa.toByte(), 0xde.toByte(), 0x40.toByte()
        )
    )

    fun currentKey(): ByteArray = keyFor(CURRENT_KEY_VERSION)

    fun keyFor(keyVersion: Byte): ByteArray =
        KEYS[keyVersion] ?: throw BackupKeyNotFoundException(keyVersion)
}

class BackupKeyNotFoundException(val keyVersion: Byte) :
    Exception("Unknown backup key version: $keyVersion")

package com.trama.trama.backup.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class AesGcmCodecTest {

    private val random = SecureRandom()

    private fun randomKey() = ByteArray(32).also(random::nextBytes)
    private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    @Test
    fun decryptReversesEncryptForArbitraryPlaintext() {
        val key = randomKey()
        val aad = "header-v1".toByteArray()
        val plaintext = randomBytes(4096)

        val payload = AesGcmCodec.encrypt(key, aad, plaintext)
        val decrypted = AesGcmCodec.decrypt(key, aad, payload)

        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun emptyPlaintextRoundTrips() {
        val key = randomKey()
        val aad = randomBytes(7)

        val payload = AesGcmCodec.encrypt(key, aad, ByteArray(0))

        assertArrayEquals(ByteArray(0), AesGcmCodec.decrypt(key, aad, payload))
    }

    @Test
    fun sameInputsProduceDifferentCiphertextEachTime() {
        val key = randomKey()
        val aad = randomBytes(7)
        val plaintext = "same plaintext".toByteArray()

        val first = AesGcmCodec.encrypt(key, aad, plaintext)
        val second = AesGcmCodec.encrypt(key, aad, plaintext)

        assertFalse(first.contentEquals(second))
        assertArrayEquals(plaintext, AesGcmCodec.decrypt(key, aad, first))
        assertArrayEquals(plaintext, AesGcmCodec.decrypt(key, aad, second))
    }

    @Test
    fun tamperingWithCiphertextByteIsRejected() {
        val key = randomKey()
        val aad = randomBytes(7)
        val payload = AesGcmCodec.encrypt(key, aad, "trama".toByteArray())
        payload[payload.size - 1] = (payload[payload.size - 1] + 1).toByte()

        assertThrows(AEADBadTagException::class.java) {
            AesGcmCodec.decrypt(key, aad, payload)
        }
    }

    @Test
    fun tamperingWithNonceByteIsRejected() {
        val key = randomKey()
        val aad = randomBytes(7)
        val payload = AesGcmCodec.encrypt(key, aad, "trama".toByteArray())
        payload[0] = (payload[0] + 1).toByte()

        assertThrows(AEADBadTagException::class.java) {
            AesGcmCodec.decrypt(key, aad, payload)
        }
    }

    @Test
    fun tamperingWithAadIsRejected() {
        val key = randomKey()
        val aad = "original-header".toByteArray()
        val payload = AesGcmCodec.encrypt(key, aad, "trama".toByteArray())

        assertThrows(AEADBadTagException::class.java) {
            AesGcmCodec.decrypt(key, "tampered-header!".toByteArray(), payload)
        }
    }

    @Test
    fun wrongKeyIsRejected() {
        val aad = randomBytes(7)
        val payload = AesGcmCodec.encrypt(randomKey(), aad, "trama".toByteArray())

        assertThrows(AEADBadTagException::class.java) {
            AesGcmCodec.decrypt(randomKey(), aad, payload)
        }
    }

    /**
     * No usamos un vector de prueba NIST "conocido" hardcodeado: el riesgo de transcribir mal un
     * valor de referencia y crear un oráculo falso es mayor que el valor de la prueba, dado que
     * [AesGcmCodec] es solo una fina capa sobre `javax.crypto.Cipher` (la implementación AES-GCM en
     * sí la aporta el proveedor JCE de la JVM/Android, no este código). En su lugar, verificamos
     * aquí el formato de bytes (`nonce || ciphertext+tag`) cifrando/descifrando manualmente con
     * `Cipher` en crudo, de forma independiente al propio codec.
     */
    @Test
    fun payloadLayoutIsNoncePrependedToJceCiphertext() {
        val key = randomKey()
        val aad = randomBytes(7)
        val plaintext = "layout check".toByteArray()

        val payload = AesGcmCodec.encrypt(key, aad, plaintext)
        val nonce = payload.copyOfRange(0, 12)
        val ciphertextAndTag = payload.copyOfRange(12, payload.size)

        val rawCipher = Cipher.getInstance("AES/GCM/NoPadding")
        rawCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        rawCipher.updateAAD(aad)

        assertArrayEquals(plaintext, rawCipher.doFinal(ciphertextAndTag))
    }
}

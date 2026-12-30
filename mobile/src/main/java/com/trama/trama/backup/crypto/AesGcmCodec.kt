package com.trama.trama.backup.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Única primitiva criptográfica del sistema de backup: AES-256-GCM. Su tag de autenticación ya
 * cubre confidencialidad e integridad del [payload] en un solo paso; pasar el header serializado
 * como [aad] ata también esos bytes en claro a la misma verificación, sin necesitar una capa de
 * firma/HMAC separada (ver diseño de arquitectura acordado).
 */
object AesGcmCodec {

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val NONCE_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    private val secureRandom = SecureRandom()

    /** Devuelve `nonce (12B) || ciphertext || tag (16B)`. */
    fun encrypt(key: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_LENGTH_BYTES).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, nonce))
        cipher.updateAAD(aad)
        return nonce + cipher.doFinal(plaintext)
    }

    /**
     * Descifra `nonce || ciphertext || tag`. Lanza [AEADBadTagException] si un solo byte del
     * [payload] o del [aad] ha sido modificado — quien llame no debe capturar esa excepción para
     * "reparar" nada, solo para rechazar la restauración.
     */
    fun decrypt(key: ByteArray, aad: ByteArray, payload: ByteArray): ByteArray {
        require(payload.size > NONCE_LENGTH_BYTES) { "Payload too short to contain a nonce" }
        val nonce = payload.copyOfRange(0, NONCE_LENGTH_BYTES)
        val ciphertext = payload.copyOfRange(NONCE_LENGTH_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }
}

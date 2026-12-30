package com.trama.trama.backup.pipeline

import com.trama.trama.backup.crypto.AesGcmCodec
import com.trama.trama.backup.crypto.BackupHeader
import com.trama.trama.backup.crypto.BackupKeyNotFoundException
import com.trama.trama.backup.crypto.BackupKeyProvider
import com.trama.trama.backup.domain.BackupModuleRegistry
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.backup.format.BackupFormat
import com.trama.trama.backup.payload.BackupCompressor
import com.trama.trama.backup.payload.BackupDecompressionException
import com.trama.trama.backup.payload.BackupManifestJson
import javax.crypto.AEADBadTagException
import org.json.JSONException
import org.json.JSONObject

/**
 * Verifica primero, parsea después. Si la firma AES-GCM no es válida se rechaza el archivo entero
 * antes de descomprimir o tocar un solo byte de JSON — así el parser nunca llega a ver contenido
 * no autenticado.
 */
class BackupReader(private val registry: BackupModuleRegistry) {

    fun read(bytes: ByteArray): BackupReadResult {
        if (bytes.size <= BackupFormat.HEADER_LENGTH) {
            return rejected(BackupRejectionCode.TOO_SMALL, "File too small to be a Trama backup")
        }

        val headerBytes = bytes.copyOfRange(0, BackupFormat.HEADER_LENGTH)
        val payloadBytes = bytes.copyOfRange(BackupFormat.HEADER_LENGTH, bytes.size)

        val header = try {
            BackupHeader.parse(headerBytes)
        } catch (e: IllegalArgumentException) {
            return rejected(BackupRejectionCode.INVALID_HEADER, "Not a Trama backup file: ${e.message}")
        }

        val key = try {
            BackupKeyProvider.keyFor(header.keyVersion)
        } catch (e: BackupKeyNotFoundException) {
            return rejected(
                BackupRejectionCode.UNSUPPORTED_KEY_VERSION,
                "Unsupported backup key version: ${header.keyVersion}"
            )
        }

        val compressed = try {
            AesGcmCodec.decrypt(key, headerBytes, payloadBytes)
        } catch (e: AEADBadTagException) {
            return rejected(
                BackupRejectionCode.INTEGRITY_CHECK_FAILED,
                "Integrity check failed: the file has been modified or is corrupted"
            )
        }

        val plaintext = try {
            BackupCompressor.decompress(compressed, MAX_UNCOMPRESSED_SIZE_BYTES)
        } catch (e: BackupDecompressionException) {
            return rejected(BackupRejectionCode.CORRUPT_CONTENT, "Corrupt backup content: ${e.message}")
        }

        val rootJson: JSONObject
        val manifestJson: JSONObject
        val modulesJson: JSONObject
        try {
            rootJson = JSONObject(String(plaintext, Charsets.UTF_8))
            manifestJson = rootJson.getJSONObject("manifest")
            modulesJson = rootJson.getJSONObject("modules")
        } catch (e: JSONException) {
            return rejected(BackupRejectionCode.MALFORMED_CONTENT, "Malformed backup content: ${e.message}")
        }

        val manifest = when (val result = BackupManifestJson.deserialize(manifestJson)) {
            is ValidationResult.Invalid ->
                return rejected(BackupRejectionCode.INVALID_MANIFEST, "Invalid manifest", result.errors)
            is ValidationResult.Valid -> result.value
        }

        val moduleData = mutableMapOf<String, Any?>()
        val errors = mutableListOf<ValidationError>()

        for (handler in registry.all()) {
            if (!modulesJson.has(handler.moduleId)) continue

            val backupModuleVersion = manifest.moduleVersions[handler.moduleId]
            if (backupModuleVersion != null && backupModuleVersion > handler.schemaVersion) {
                // Módulo de una versión de Trama más nueva que esta app: se ignora, no se rechaza
                // el resto del backup por ello (compatibilidad hacia atrás).
                continue
            }

            val rawValue = modulesJson.get(handler.moduleId)
            when (val result = handler.validateJson(rawValue)) {
                is ValidationResult.Invalid -> errors += result.errors
                is ValidationResult.Valid -> moduleData[handler.moduleId] = result.value
            }
        }

        if (errors.isNotEmpty()) {
            return rejected(BackupRejectionCode.MODULE_VALIDATION_FAILED, "Module validation failed", errors)
        }

        return BackupReadResult.Success(manifest, moduleData)
    }

    private fun rejected(
        code: BackupRejectionCode,
        reason: String,
        errors: List<ValidationError> = emptyList()
    ) = BackupReadResult.Rejected(code, reason, errors)

    companion object {
        const val MAX_UNCOMPRESSED_SIZE_BYTES = 256 * 1024 * 1024
    }
}

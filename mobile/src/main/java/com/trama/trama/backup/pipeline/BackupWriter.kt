package com.trama.trama.backup.pipeline

import com.trama.trama.backup.crypto.AesGcmCodec
import com.trama.trama.backup.crypto.BackupHeader
import com.trama.trama.backup.crypto.BackupKeyProvider
import com.trama.trama.backup.domain.BackupManifest
import com.trama.trama.backup.domain.BackupModuleRegistry
import com.trama.trama.backup.format.BackupFormat
import com.trama.trama.backup.payload.BackupCompressor
import com.trama.trama.backup.payload.BackupManifestJson
import java.util.UUID
import org.json.JSONObject

/**
 * Ensambla `header.bin || payload.bin` (ver diseño acordado): el header en claro va como AAD de
 * AES-256-GCM, así que cualquier manipulación de esos bytes también invalida la verificación
 * aunque no viajen cifrados. Todo lo funcional (manifest + módulos) vive dentro del payload
 * cifrado.
 */
class BackupWriter(
    private val registry: BackupModuleRegistry,
    private val tramaVersionName: String,
    private val sourcePlatform: String? = null
) {
    suspend fun write(): ByteArray {
        val modulesJson = JSONObject()
        val moduleVersions = linkedMapOf<String, Int>()
        for (handler in registry.all()) {
            modulesJson.put(handler.moduleId, handler.exportJson())
            moduleVersions[handler.moduleId] = handler.schemaVersion
        }

        val manifest = BackupManifest(
            backupId = UUID.randomUUID().toString(),
            createdAtEpochMillis = System.currentTimeMillis(),
            formatVersion = BackupFormat.FORMAT_VERSION.toInt(),
            tramaVersionName = tramaVersionName,
            moduleVersions = moduleVersions,
            sourcePlatform = sourcePlatform
        )

        val rootJson = JSONObject().apply {
            put("manifest", BackupManifestJson.serialize(manifest))
            put("modules", modulesJson)
        }

        val compressed = BackupCompressor.compress(rootJson.toString().toByteArray(Charsets.UTF_8))
        val header = BackupHeader.current()
        val headerBytes = header.toBytes()
        val encryptedPayload = AesGcmCodec.encrypt(BackupKeyProvider.currentKey(), headerBytes, compressed)
        return headerBytes + encryptedPayload
    }
}

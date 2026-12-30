package com.trama.trama.backup.payload

import com.trama.trama.backup.domain.BackupManifest
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.backup.format.BackupFormat
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "manifest"

/**
 * El manifest vive dentro del payload cifrado (nunca en el header en claro). Aun así, tras pasar
 * la verificación AES-GCM, se valida su estructura y rangos explícitamente antes de construir un
 * [BackupManifest] — así un bug de una versión futura de Trama que produjese un manifest mal
 * formado no llega nunca a asumirse válido silenciosamente.
 */
object BackupManifestJson {

    fun serialize(manifest: BackupManifest): JSONObject =
        JSONObject().apply {
            put("backupId", manifest.backupId)
            put("createdAtEpochMillis", manifest.createdAtEpochMillis)
            put("formatVersion", manifest.formatVersion)
            put("tramaVersionName", manifest.tramaVersionName)
            put("moduleVersions", JSONObject(manifest.moduleVersions))
            manifest.sourcePlatform?.let { put("sourcePlatform", it) }
        }

    fun deserialize(json: JSONObject): ValidationResult<BackupManifest> {
        val backupId: String
        val createdAtEpochMillis: Long
        val formatVersion: Int
        val tramaVersionName: String
        val moduleVersionsJson: JSONObject
        try {
            backupId = json.getString("backupId")
            createdAtEpochMillis = json.getLong("createdAtEpochMillis")
            formatVersion = json.getInt("formatVersion")
            tramaVersionName = json.getString("tramaVersionName")
            moduleVersionsJson = json.getJSONObject("moduleVersions")
        } catch (e: JSONException) {
            return ValidationResult.Invalid(
                listOf(ValidationError(MODULE_ID, "manifest", "Malformed manifest: ${e.message}"))
            )
        }

        val errors = mutableListOf<ValidationError>()

        if (backupId.isBlank()) {
            errors += ValidationError(MODULE_ID, "backupId", "backupId must not be blank")
        }
        if (createdAtEpochMillis <= 0) {
            errors += ValidationError(
                MODULE_ID, "createdAtEpochMillis", "createdAtEpochMillis must be positive"
            )
        }
        if (formatVersion < 1 || formatVersion > BackupFormat.FORMAT_VERSION) {
            errors += ValidationError(
                MODULE_ID,
                "formatVersion",
                "Unsupported format version $formatVersion " +
                    "(this Trama supports up to ${BackupFormat.FORMAT_VERSION})"
            )
        }
        if (tramaVersionName.isBlank()) {
            errors += ValidationError(MODULE_ID, "tramaVersionName", "tramaVersionName must not be blank")
        }

        val moduleVersions = mutableMapOf<String, Int>()
        for (key in moduleVersionsJson.keys()) {
            val value = moduleVersionsJson.opt(key)
            when {
                value !is Number -> errors += ValidationError(
                    MODULE_ID, "moduleVersions.$key", "module version must be an integer"
                )
                value.toInt() < 1 -> errors += ValidationError(
                    MODULE_ID, "moduleVersions.$key", "module version must be >= 1"
                )
                else -> moduleVersions[key] = value.toInt()
            }
        }

        if (errors.isNotEmpty()) {
            return ValidationResult.Invalid(errors)
        }

        return ValidationResult.Valid(
            BackupManifest(
                backupId = backupId,
                createdAtEpochMillis = createdAtEpochMillis,
                formatVersion = formatVersion,
                tramaVersionName = tramaVersionName,
                moduleVersions = moduleVersions,
                sourcePlatform = json.optString("sourcePlatform").takeIf { it.isNotBlank() }
            )
        )
    }
}

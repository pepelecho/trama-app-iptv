package com.trama.trama.backup.modules.lastplayedchannel

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.LastPlayedChannelStore
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "lastPlayedChannel"

/** Respalda el último canal en directo reproducido (para "reanudar donde lo dejaste" al abrir
 * la app): payload único en `SharedPreferences`, no en Room. */
class LastPlayedChannelBackupHandler(
    private val store: LastPlayedChannelStore
) : BackupModuleHandler<String?, String?> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: String?): Any =
        raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject.NULL

    override fun fromJson(value: Any): ValidationResult<String?> {
        if (value == JSONObject.NULL) return ValidationResult.Valid(null)
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "lastPlayedChannel", "Expected a JSON object or null"))
        )
        return ValidationResult.Valid(json.toString())
    }

    override suspend fun export(): String? = store.rawPayloadOrNull()

    override fun validate(raw: String?): ValidationResult<String?> {
        if (raw == null) return ValidationResult.Valid(null)
        val streamUrl = try {
            JSONObject(raw).optString("streamUrl").trim()
        } catch (e: JSONException) {
            return ValidationResult.Invalid(
                listOf(ValidationError(MODULE_ID, "payload", "payload is not valid JSON: ${e.message}"))
            )
        }
        if (streamUrl.isBlank()) {
            return ValidationResult.Invalid(
                listOf(ValidationError(MODULE_ID, "payload.streamUrl", "streamUrl must not be blank"))
            )
        }
        return ValidationResult.Valid(raw)
    }

    override suspend fun restore(data: String?) {
        store.restoreRawPayload(data)
    }
}

package com.trama.trama.backup.modules.smbservers

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.SmbServerDao
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "smbServers"

/**
 * Servidores SMB guardados (gestor de archivos unificado). Una copia anterior que no trae este
 * módulo no lo toca al restaurar: la lista actual se conserva.
 */
class SmbServersBackupHandler(
    private val smbServerDao: SmbServerDao?
) : BackupModuleHandler<List<SmbServerDto>, List<SmbServerDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<SmbServerDto>): Any =
        JSONArray().apply {
            raw.forEach { dto ->
                put(
                    JSONObject().apply {
                        put("name", dto.name)
                        put("host", dto.host)
                        put("share", dto.share)
                        put("username", dto.username ?: JSONObject.NULL)
                        put("password", dto.password ?: JSONObject.NULL)
                    }
                )
            }
        }

    override fun fromJson(value: Any): ValidationResult<List<SmbServerDto>> {
        val array = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "smbServers", "Expected a JSON array"))
        )
        val result = mutableListOf<SmbServerDto>()
        for (index in 0 until array.length()) {
            val obj = try {
                array.getJSONObject(index)
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Element is not a JSON object: ${e.message}"))
                )
            }
            try {
                result += SmbServerDto(
                    name = obj.getString("name"),
                    host = obj.getString("host"),
                    share = obj.optString("share", ""),
                    username = nullableString(obj, "username"),
                    password = nullableString(obj, "password")
                )
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Malformed SMB server entry: ${e.message}"))
                )
            }
        }
        return ValidationResult.Valid(result)
    }

    override suspend fun export(): List<SmbServerDto> =
        requireNotNull(smbServerDao) { "smbServerDao no disponible" }.getAll().map { it.toDto() }

    override fun validate(raw: List<SmbServerDto>): ValidationResult<List<SmbServerDto>> {
        val errors = mutableListOf<ValidationError>()
        raw.forEachIndexed { index, dto ->
            if (dto.name.isBlank()) {
                errors += ValidationError(MODULE_ID, "[$index].name", "name must not be blank")
            }
            if (dto.host.isBlank()) {
                errors += ValidationError(MODULE_ID, "[$index].host", "host must not be blank")
            }
        }
        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<SmbServerDto>) {
        requireNotNull(smbServerDao) { "smbServerDao no disponible" }.replaceAll(data.map { it.toEntity() })
    }

    private fun nullableString(obj: JSONObject, key: String): String? =
        if (!obj.has(key) || obj.isNull(key)) null else obj.getString(key)
}

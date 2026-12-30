package com.trama.trama.backup.modules.watchhistory

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.WatchHistoryDao
import org.json.JSONArray
import org.json.JSONObject

private const val MODULE_ID = "watchHistory"

class WatchHistoryBackupHandler(
    private val watchHistoryDao: WatchHistoryDao
) : BackupModuleHandler<List<WatchHistoryEntryDto>, List<WatchHistoryEntryDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<WatchHistoryEntryDto>): Any = WatchHistoryJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<WatchHistoryEntryDto>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "watchHistory", "Expected a JSON array"))
        )
        return WatchHistoryJson.deserialize(json)
    }

    override suspend fun export(): List<WatchHistoryEntryDto> =
        watchHistoryDao.getAll().map { it.toDto() }

    override fun validate(raw: List<WatchHistoryEntryDto>): ValidationResult<List<WatchHistoryEntryDto>> {
        val errors = mutableListOf<ValidationError>()

        val duplicateKeys = raw.groupingBy { it.itemKey }.eachCount().filterValues { it > 1 }.keys
        if (duplicateKeys.isNotEmpty()) {
            errors += ValidationError(MODULE_ID, "itemKey", "Duplicate item keys: $duplicateKeys")
        }

        raw.forEachIndexed { index, dto ->
            val prefix = "[$index]"
            if (dto.itemKey.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.itemKey", "itemKey must not be blank")
            }
            if (dto.watchedAt <= 0) {
                errors += ValidationError(MODULE_ID, "$prefix.watchedAt", "watchedAt must be positive")
            }
            runCatching { JSONObject(dto.payloadJson) }.onFailure {
                errors += ValidationError(MODULE_ID, "$prefix.payloadJson", "payloadJson is not valid JSON")
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<WatchHistoryEntryDto>) {
        watchHistoryDao.replaceAll(data.map { it.toEntity() })
    }
}

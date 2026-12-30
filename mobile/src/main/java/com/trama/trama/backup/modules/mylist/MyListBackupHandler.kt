package com.trama.trama.backup.modules.mylist

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.MyListDao
import com.trama.trama.data.local.enums.MyListEntryType
import org.json.JSONArray
import org.json.JSONObject

private const val MODULE_ID = "myList"

class MyListBackupHandler(
    private val myListDao: MyListDao
) : BackupModuleHandler<List<MyListEntryDto>, List<MyListEntryDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<MyListEntryDto>): Any = MyListJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<MyListEntryDto>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "myList", "Expected a JSON array"))
        )
        return MyListJson.deserialize(json)
    }

    override suspend fun export(): List<MyListEntryDto> =
        myListDao.getAll().map { it.toDto() }

    override fun validate(raw: List<MyListEntryDto>): ValidationResult<List<MyListEntryDto>> {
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
            if (dto.entryType !in ENTRY_TYPE_VALUES) {
                errors += ValidationError(MODULE_ID, "$prefix.entryType", "Unknown entry type '${dto.entryType}'")
            }
            if (dto.addedAt <= 0) {
                errors += ValidationError(MODULE_ID, "$prefix.addedAt", "addedAt must be positive")
            }
            runCatching { JSONObject(dto.payloadJson) }.onFailure {
                errors += ValidationError(MODULE_ID, "$prefix.payloadJson", "payloadJson is not valid JSON")
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<MyListEntryDto>) {
        myListDao.replaceAll(data.map { it.toEntity() })
    }

    private companion object {
        val ENTRY_TYPE_VALUES = MyListEntryType.entries.map { it.name }.toSet()
    }
}

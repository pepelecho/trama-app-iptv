package com.trama.trama.backup.modules.recordings

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.RecordingDao
import com.trama.trama.data.local.enums.RecordingJobStatus
import org.json.JSONArray

private const val MODULE_ID = "recordings"

class RecordingsBackupHandler(
    private val recordingDao: RecordingDao
) : BackupModuleHandler<List<RecordingDto>, List<RecordingDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<RecordingDto>): Any = RecordingJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<RecordingDto>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "recordings", "Expected a JSON array"))
        )
        return RecordingJson.deserialize(json)
    }

    override suspend fun export(): List<RecordingDto> =
        recordingDao.getAll().map { it.toDto() }

    override fun validate(raw: List<RecordingDto>): ValidationResult<List<RecordingDto>> {
        val errors = mutableListOf<ValidationError>()

        raw.forEachIndexed { index, dto ->
            val prefix = "[$index]"
            if (dto.name.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.name", "name must not be blank")
            }
            if (dto.channelId.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.channelId", "channelId must not be blank")
            }
            if (dto.streamUrl.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.streamUrl", "streamUrl must not be blank")
            }
            if (dto.status !in STATUS_VALUES) {
                errors += ValidationError(MODULE_ID, "$prefix.status", "Unknown status '${dto.status}'")
            }
            if (dto.startAtEpochMs <= 0) {
                errors += ValidationError(MODULE_ID, "$prefix.startAtEpochMs", "startAtEpochMs must be positive")
            }
            if (dto.durationMinutes < 0) {
                errors += ValidationError(MODULE_ID, "$prefix.durationMinutes", "durationMinutes must not be negative")
            }
            if (dto.repeatDaysMask < 0) {
                errors += ValidationError(MODULE_ID, "$prefix.repeatDaysMask", "repeatDaysMask must not be negative")
            }
            if (dto.createdAtEpochMs <= 0) {
                errors += ValidationError(MODULE_ID, "$prefix.createdAtEpochMs", "createdAtEpochMs must be positive")
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<RecordingDto>) {
        recordingDao.replaceAll(data.map { it.toEntity() })
    }

    private companion object {
        val STATUS_VALUES = RecordingJobStatus.entries.map { it.name }.toSet()
    }
}

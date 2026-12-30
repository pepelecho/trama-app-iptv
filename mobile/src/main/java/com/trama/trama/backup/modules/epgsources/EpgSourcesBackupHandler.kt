package com.trama.trama.backup.modules.epgsources

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.EpgSourceDao
import org.json.JSONArray

private const val MODULE_ID = "epgSources"

class EpgSourcesBackupHandler(
    private val epgSourceDao: EpgSourceDao
) : BackupModuleHandler<List<EpgSourceDto>, List<EpgSourceDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.TRAMA_DATABASE

    override fun toJson(raw: List<EpgSourceDto>): Any = EpgSourceJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<EpgSourceDto>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "epgSources", "Expected a JSON array"))
        )
        return EpgSourceJson.deserialize(json)
    }

    override suspend fun export(): List<EpgSourceDto> =
        epgSourceDao.getAll().map { it.toDto() }

    override fun validate(raw: List<EpgSourceDto>): ValidationResult<List<EpgSourceDto>> {
        val errors = mutableListOf<ValidationError>()

        raw.forEachIndexed { index, dto ->
            val prefix = "[$index]"
            if (dto.name.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.name", "name must not be blank")
            }
            if (dto.url.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.url", "url must not be blank")
            }
            if (dto.cacheRetentionHours < 0) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.cacheRetentionHours", "cacheRetentionHours must not be negative"
                )
            }
            // 0 = "Actualizar al abrir la app" (PlaylistUpdatePolicy.ON_APP_OPEN_HOURS): es un valor válido.
            if (dto.updateIntervalHours != null && dto.updateIntervalHours < 0) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.updateIntervalHours", "updateIntervalHours must not be negative when present"
                )
            }
            if (dto.position < 0) {
                errors += ValidationError(MODULE_ID, "$prefix.position", "position must not be negative")
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<EpgSourceDto>) {
        epgSourceDao.replaceAll(data.map { it.toEntity() })
    }
}

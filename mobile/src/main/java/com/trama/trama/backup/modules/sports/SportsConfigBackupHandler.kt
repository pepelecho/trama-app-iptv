package com.trama.trama.backup.modules.sports

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.SportsConfigDao
import com.trama.trama.data.local.entities.SportsCacheMetaEntity
import org.json.JSONObject

private const val MODULE_ID = "sports"

class SportsConfigBackupHandler(
    private val sportsConfigDao: SportsConfigDao
) : BackupModuleHandler<SportsConfigDto, SportsConfigDto> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: SportsConfigDto): Any = SportsConfigJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<SportsConfigDto> {
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "sports", "Expected a JSON object"))
        )
        return SportsConfigJson.deserialize(json)
    }

    override suspend fun export(): SportsConfigDto {
        val cacheMeta = sportsConfigDao.getCacheMeta() ?: SportsCacheMetaEntity()
        return SportsConfigDto(
            priorities = sportsConfigDao.getSportPriorities().map { it.toDto() },
            filters = sportsConfigDao.getFilterSports().map { it.toDto() },
            featuredRules = sportsConfigDao.getFeaturedRules().map { it.toDto() },
            cacheConfig = cacheMeta.toConfigDto()
        )
    }

    override fun validate(raw: SportsConfigDto): ValidationResult<SportsConfigDto> {
        val errors = mutableListOf<ValidationError>()

        val duplicatePriorities = raw.priorities.groupingBy { it.sportName }.eachCount().filterValues { it > 1 }.keys
        if (duplicatePriorities.isNotEmpty()) {
            errors += ValidationError(MODULE_ID, "priorities", "Duplicate sport names: $duplicatePriorities")
        }
        raw.priorities.forEachIndexed { index, dto ->
            if (dto.sportName.isBlank()) {
                errors += ValidationError(MODULE_ID, "priorities[$index].sportName", "sportName must not be blank")
            }
        }

        val duplicateFilters = raw.filters.groupingBy { it.sportName }.eachCount().filterValues { it > 1 }.keys
        if (duplicateFilters.isNotEmpty()) {
            errors += ValidationError(MODULE_ID, "filters", "Duplicate sport names: $duplicateFilters")
        }
        raw.filters.forEachIndexed { index, dto ->
            if (dto.sportName.isBlank()) {
                errors += ValidationError(MODULE_ID, "filters[$index].sportName", "sportName must not be blank")
            }
        }

        val duplicateRules = raw.featuredRules.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        if (duplicateRules.isNotEmpty()) {
            errors += ValidationError(MODULE_ID, "featuredRules", "Duplicate rule ids: $duplicateRules")
        }
        raw.featuredRules.forEachIndexed { index, dto ->
            if (dto.id.isBlank()) {
                errors += ValidationError(MODULE_ID, "featuredRules[$index].id", "id must not be blank")
            }
        }

        if (raw.cacheConfig.selectedChannelsJson.isNotBlank()) {
            runCatching { JSONObject(raw.cacheConfig.selectedChannelsJson) }.onFailure {
                errors += ValidationError(
                    MODULE_ID, "cacheConfig.selectedChannelsJson", "selectedChannelsJson is not a valid JSON object"
                )
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: SportsConfigDto) {
        sportsConfigDao.replaceAllConfig(
            priorities = data.priorities.map { it.toEntity() },
            filters = data.filters.map { it.toEntity() },
            featuredRules = data.featuredRules.map { it.toEntity() },
            cacheMeta = data.cacheConfig.toEntity()
        )
    }
}

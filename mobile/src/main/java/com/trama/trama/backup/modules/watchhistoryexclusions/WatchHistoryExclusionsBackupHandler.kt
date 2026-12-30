package com.trama.trama.backup.modules.watchhistoryexclusions

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.backup.modules.support.StringListJson
import com.trama.trama.data.repository.WatchHistoryRepository
import org.json.JSONArray

private const val MODULE_ID = "watchHistoryExclusions"

/**
 * Respalda las claves ocultadas por el mecanismo legado de "Eliminar del historial": vivían en
 * `SharedPreferences`, no en Room (ver comentario en [WatchHistoryRepository]). Ya no se generan
 * exclusiones nuevas — [WatchHistoryRepository.removeFromContinueWatching] ahora borra la fila
 * directamente, así que ese caso ya lo cubre el módulo `watchHistory` — pero este módulo sigue
 * haciendo falta para no perder exclusiones ya guardadas con el mecanismo anterior.
 */
class WatchHistoryExclusionsBackupHandler(
    private val watchHistoryRepository: WatchHistoryRepository
) : BackupModuleHandler<List<String>, List<String>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<String>): Any = StringListJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<String>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "watchHistoryExclusions", "Expected a JSON array"))
        )
        return StringListJson.deserialize(MODULE_ID, "itemKey", json)
    }

    override suspend fun export(): List<String> =
        watchHistoryRepository.allContinueWatchingExclusions().toList()

    override fun validate(raw: List<String>): ValidationResult<List<String>> {
        val errors = mutableListOf<ValidationError>()
        raw.forEachIndexed { index, itemKey ->
            if (itemKey.isBlank()) {
                errors += ValidationError(MODULE_ID, "[$index]", "itemKey must not be blank")
            }
        }
        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<String>) {
        watchHistoryRepository.replaceContinueWatchingExclusions(data)
    }
}

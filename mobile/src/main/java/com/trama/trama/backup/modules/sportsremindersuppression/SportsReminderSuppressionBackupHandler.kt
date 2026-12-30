package com.trama.trama.backup.modules.sportsremindersuppression

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.backup.modules.support.StringListJson
import com.trama.trama.reminders.SportsAutoReminderSuppressionStore
import org.json.JSONArray

private const val MODULE_ID = "sportsReminderSuppression"

/** Respalda los eventos de deportes que el usuario silenció manualmente para no recibir su
 * recordatorio automático ([SportsAutoReminderSuppressionStore]): también vive en `SharedPreferences`. */
class SportsReminderSuppressionBackupHandler(
    private val store: SportsAutoReminderSuppressionStore
) : BackupModuleHandler<List<String>, List<String>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: List<String>): Any = StringListJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<String>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "sportsReminderSuppression", "Expected a JSON array"))
        )
        return StringListJson.deserialize(MODULE_ID, "idTopic", json)
    }

    override suspend fun export(): List<String> = store.allSuppressedTopics().toList()

    override fun validate(raw: List<String>): ValidationResult<List<String>> {
        val errors = mutableListOf<ValidationError>()
        raw.forEachIndexed { index, idTopic ->
            if (idTopic.isBlank()) {
                errors += ValidationError(MODULE_ID, "[$index]", "idTopic must not be blank")
            }
        }
        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<String>) {
        store.replaceAllSuppressedTopics(data)
    }
}

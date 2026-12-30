package com.trama.trama.backup.modules.tvdevice

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.TvDevicePrefs
import org.json.JSONObject

private const val MODULE_ID = "tvDeviceSettings"

/**
 * Opciones que solo se ven en Android TV y viven en [TvDevicePrefs] (fuera de `AppConfig`):
 * "Abrir al encender", "Abrir tras despertar del modo suspensión" y "Despertar tras el modo de
 * suspensión" (recordatorios).
 *
 * Se exportan y se restauran TAL CUAL en cualquier dispositivo: un móvil las guarda aunque no las
 * use, para que una copia TV -> móvil -> TV no las pierda. Solo estas tres claves, una a una:
 * [TvDevicePrefs] guarda además ESTADO del ciclo de vida (instantes de `elapsedRealtime`, vueltas a
 * Inicio pendientes...) que en otro dispositivo, o tras reiniciar, no significa nada y no debe
 * copiarse nunca.
 *
 * Un campo ausente en el fichero deja el valor actual sin tocar; los respaldos anteriores a este
 * módulo ni siquiera lo traen (`BackupReader` se salta los módulos que faltan).
 */
class TvDeviceSettingsBackupHandler(
    private val prefs: TvDevicePrefs
) : BackupModuleHandler<TvDeviceSettingsDto, TvDeviceSettingsDto> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    // No toca ninguna base de datos; se declara junto a los demás módulos de ajustes del usuario.
    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override suspend fun export(): TvDeviceSettingsDto = TvDeviceSettingsDto(
        openOnBoot = prefs.openOnBoot,
        openAfterWake = prefs.openAfterWake,
        reminderWakeFromSleep = prefs.reminderWakeFromSleep
    )

    override fun toJson(raw: TvDeviceSettingsDto): Any = JSONObject().apply {
        raw.openOnBoot?.let { put(KEY_OPEN_ON_BOOT, it) }
        raw.openAfterWake?.let { put(KEY_OPEN_AFTER_WAKE, it) }
        raw.reminderWakeFromSleep?.let { put(KEY_REMINDER_WAKE, it) }
    }

    override fun fromJson(value: Any): ValidationResult<TvDeviceSettingsDto> {
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, MODULE_ID, "Expected a JSON object"))
        )
        val errors = mutableListOf<ValidationError>()
        fun readBoolean(key: String): Boolean? {
            if (!json.has(key)) return null
            val raw = json.opt(key)
            if (raw !is Boolean) {
                errors += ValidationError(MODULE_ID, key, "$key must be a boolean")
                return null
            }
            return raw
        }
        val dto = TvDeviceSettingsDto(
            openOnBoot = readBoolean(KEY_OPEN_ON_BOOT),
            openAfterWake = readBoolean(KEY_OPEN_AFTER_WAKE),
            reminderWakeFromSleep = readBoolean(KEY_REMINDER_WAKE)
        )
        return if (errors.isEmpty()) ValidationResult.Valid(dto) else ValidationResult.Invalid(errors)
    }

    override fun validate(raw: TvDeviceSettingsDto): ValidationResult<TvDeviceSettingsDto> =
        ValidationResult.Valid(raw)

    override suspend fun restore(data: TvDeviceSettingsDto) {
        data.openOnBoot?.let { prefs.openOnBoot = it }
        data.openAfterWake?.let { prefs.openAfterWake = it }
        data.reminderWakeFromSleep?.let { prefs.reminderWakeFromSleep = it }
    }

    private companion object {
        const val KEY_OPEN_ON_BOOT = "openOnBoot"
        const val KEY_OPEN_AFTER_WAKE = "openAfterWake"
        const val KEY_REMINDER_WAKE = "reminderWakeFromSleep"
    }
}

/** `null` = el fichero no traía esa opción: se deja la actual. */
data class TvDeviceSettingsDto(
    val openOnBoot: Boolean?,
    val openAfterWake: Boolean?,
    val reminderWakeFromSleep: Boolean?
)

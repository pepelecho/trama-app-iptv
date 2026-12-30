package com.trama.trama.backup.modules.splitvpn

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.core.net.splitvpn.SplitVpnPrefs
import com.trama.trama.core.net.splitvpn.SplitVpnSettings
import org.json.JSONObject

private const val MODULE_ID = "splitVpn"

/**
 * Opciones del registro de destinos de red para el split VPN (función beta): el interruptor y la
 * carpeta. El nombre del dispositivo se queda fuera a propósito (ver [SplitVpnSettings]).
 *
 * Un campo ausente en el fichero deja el valor actual sin tocar. La carpeta se valida: acaba como
 * parte de una ruta SMB, así que solo se admiten nombres seguros.
 */
class SplitVpnBackupHandler(
    private val settings: SplitVpnSettings
) : BackupModuleHandler<SplitVpnDto, SplitVpnDto> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    // No toca ninguna base de datos; se declara junto a los demás módulos de ajustes del usuario.
    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override suspend fun export(): SplitVpnDto = SplitVpnDto(enabled = settings.enabled, folder = settings.folder)

    override fun toJson(raw: SplitVpnDto): Any = JSONObject().apply {
        raw.enabled?.let { put(KEY_ENABLED, it) }
        raw.folder?.let { put(KEY_FOLDER, it) }
    }

    override fun fromJson(value: Any): ValidationResult<SplitVpnDto> {
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, MODULE_ID, "Expected a JSON object"))
        )
        val errors = mutableListOf<ValidationError>()
        val enabled = if (json.has(KEY_ENABLED)) {
            (json.opt(KEY_ENABLED) as? Boolean) ?: run {
                errors += ValidationError(MODULE_ID, KEY_ENABLED, "$KEY_ENABLED must be a boolean")
                null
            }
        } else null
        val folder = if (json.has(KEY_FOLDER)) {
            (json.opt(KEY_FOLDER) as? String) ?: run {
                errors += ValidationError(MODULE_ID, KEY_FOLDER, "$KEY_FOLDER must be a string")
                null
            }
        } else null
        return if (errors.isEmpty()) ValidationResult.Valid(SplitVpnDto(enabled, folder))
        else ValidationResult.Invalid(errors)
    }

    override fun validate(raw: SplitVpnDto): ValidationResult<SplitVpnDto> {
        val folder = raw.folder
        return if (folder != null && !SplitVpnPrefs.isSafeFolder(folder)) {
            ValidationResult.Invalid(listOf(ValidationError(MODULE_ID, KEY_FOLDER, "$KEY_FOLDER is not a safe folder name")))
        } else {
            ValidationResult.Valid(raw)
        }
    }

    override suspend fun restore(data: SplitVpnDto) {
        data.enabled?.let { settings.enabled = it }
        data.folder?.let { settings.folder = it }
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_FOLDER = "folder"
    }
}

/** `null` = el fichero no traía esa opción: se deja la actual. */
data class SplitVpnDto(val enabled: Boolean?, val folder: String?)

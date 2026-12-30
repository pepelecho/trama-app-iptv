package com.trama.trama.backup.modules.channelprefs

import android.content.Context
import androidx.core.content.edit
import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONObject

/**
 * Respalda un fichero de `SharedPreferences` ENTERO, tal cual, con el tipo de cada valor. Para los
 * almacenes de opciones POR CANAL, que no viven en Room y cuyas claves son dinámicas (una por
 * canal y opción), así que no tiene sentido un DTO con campos fijos:
 *  - `channel_options` ([com.trama.trama.data.local.ChannelOptionsStore]): decodificador de vídeo/
 *    audio, reproductor externo, motor y desfase de EPG elegidos en "Opciones de canal".
 *  - `channel_playback_prefs` ([com.trama.trama.data.local.ChannelPlaybackPrefsStore]): pista de
 *    subtítulos y retardos de audio/subtítulos recordados por canal.
 * Sus claves sobreviven a una restauración en otro dispositivo: derivan del id de la lista (que el
 * respaldo de listas conserva) y del `streamId`/URL del canal, no de nada local.
 *
 * Las copias de seguridad anteriores a este módulo siguen restaurándose: el lector se salta los
 * módulos que el fichero no trae (`BackupReader`), y estos almacenes se quedan como estuvieran.
 *
 * Formato: `{ "clave": { "t": "s|i|l|b|f", "v": valor } }`. El tipo va explícito porque JSON no
 * distingue Int de Long y `SharedPreferences` lanza `ClassCastException` si se lee con otro tipo
 * del que se escribió.
 */
class SharedPrefsSnapshotBackupHandler(
    context: Context,
    override val moduleId: String,
    private val prefsName: String
) : BackupModuleHandler<Map<String, Any>, Map<String, Any>> {

    private val appContext = context.applicationContext

    override val schemaVersion: Int = 1

    // No toca ninguna base de datos; se declara junto a los demás módulos de ajustes del usuario.
    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    private fun prefs() = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override suspend fun export(): Map<String, Any> =
        prefs().all.mapNotNull { (key, value) ->
            // Los Set<String> no se usan en estos almacenes; cualquier tipo no previsto se omite en
            // vez de romper el respaldo entero.
            when (value) {
                is String, is Int, is Long, is Boolean, is Float -> key to value
                else -> null
            }
        }.toMap()

    override fun toJson(raw: Map<String, Any>): Any = JSONObject().apply {
        raw.forEach { (key, value) ->
            val tag = when (value) {
                is String -> TYPE_STRING
                is Int -> TYPE_INT
                is Long -> TYPE_LONG
                is Boolean -> TYPE_BOOLEAN
                is Float -> TYPE_FLOAT
                else -> return@forEach
            }
            put(key, JSONObject().put(KEY_TYPE, tag).put(KEY_VALUE, if (value is Float) value.toDouble() else value))
        }
    }

    override fun fromJson(value: Any): ValidationResult<Map<String, Any>> {
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(moduleId, moduleId, "Expected a JSON object"))
        )
        val errors = mutableListOf<ValidationError>()
        val result = LinkedHashMap<String, Any>()
        for (key in json.keys()) {
            val entry = json.optJSONObject(key)
            val parsed: Any? = when (entry?.optString(KEY_TYPE)) {
                TYPE_STRING -> entry.opt(KEY_VALUE) as? String
                TYPE_INT -> (entry.opt(KEY_VALUE) as? Number)?.toInt()
                TYPE_LONG -> (entry.opt(KEY_VALUE) as? Number)?.toLong()
                TYPE_BOOLEAN -> entry.opt(KEY_VALUE) as? Boolean
                TYPE_FLOAT -> (entry.opt(KEY_VALUE) as? Number)?.toFloat()
                else -> null
            }
            if (parsed == null) {
                errors += ValidationError(moduleId, key, "Expected {t: s|i|l|b|f, v: value of that type}")
            } else {
                result[key] = parsed
            }
        }
        return if (errors.isEmpty()) ValidationResult.Valid(result) else ValidationResult.Invalid(errors)
    }

    override fun validate(raw: Map<String, Any>): ValidationResult<Map<String, Any>> {
        val errors = raw.keys.filter { it.isBlank() }
            .map { ValidationError(moduleId, "key", "key must not be blank") }
        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: Map<String, Any>) {
        prefs().edit(commit = true) {
            clear()
            data.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Float -> putFloat(key, value)
                }
            }
        }
    }

    private companion object {
        const val KEY_TYPE = "t"
        const val KEY_VALUE = "v"
        const val TYPE_STRING = "s"
        const val TYPE_INT = "i"
        const val TYPE_LONG = "l"
        const val TYPE_BOOLEAN = "b"
        const val TYPE_FLOAT = "f"
    }
}

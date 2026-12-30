package com.trama.trama.backup.domain

/**
 * Un módulo independiente del backup (playlists, configuración, favoritos, ...).
 *
 * [Raw] es la forma serializable tal cual se escribe/lee del payload (puede contener datos no
 * confiables tras una importación). [Validated] es la forma ya verificada, la única que [restore]
 * puede consumir — así ninguna ruta de restauración toca datos sin pasar por [validate] primero.
 *
 * El pipeline (`BackupWriter`/`BackupReader`/`RestoreCoordinator`) solo conoce
 * `BackupModuleHandler<*, *>` (una lista heterogénea de módulos), así que no puede llamar a
 * [export]/[toJson]/[fromJson]/[validate]/[restore] directamente sin perder el tipo concreto de
 * cada módulo. [exportJson], [validateJson] y [restoreAny] son los puntos de entrada pensados para
 * ese caso: encadenan los pasos tipados por dentro, donde [Raw]/[Validated] siguen siendo
 * concretos, y solo exponen `Any`/`Any?` hacia fuera.
 */
interface BackupModuleHandler<Raw, Validated> {

    val moduleId: String

    val schemaVersion: Int

    val databaseScope: BackupDatabaseScope

    suspend fun export(): Raw

    /** [raw] -> `JSONObject` o `JSONArray`, según convenga a este módulo. */
    fun toJson(raw: Raw): Any

    /** Mapeo estructural inverso a [toJson]. Errores de forma/tipo -> [ValidationResult.Invalid]. */
    fun fromJson(value: Any): ValidationResult<Raw>

    fun validate(raw: Raw): ValidationResult<Validated>

    suspend fun restore(data: Validated)

    suspend fun exportJson(): Any = toJson(export())

    fun validateJson(value: Any): ValidationResult<Any?> =
        when (val parsed = fromJson(value)) {
            is ValidationResult.Invalid -> parsed
            is ValidationResult.Valid -> validate(parsed.value)
        }

    @Suppress("UNCHECKED_CAST")
    suspend fun restoreAny(validated: Any?) {
        restore(validated as Validated)
    }
}

package com.trama.trama.backup.modules.playlists

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.PlaylistDao
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType
import org.json.JSONArray

private const val MODULE_ID = "playlists"

/** Id público del módulo — lo necesita [com.trama.trama.backup.pipeline.RestoreCoordinator] para
 * saber cuándo la caché de catálogo (channels/movies/series) queda potencialmente obsoleta. */
const val PLAYLISTS_MODULE_ID = MODULE_ID

/**
 * `id` se conserva a propósito (ver [PlaylistDto]): Mi Lista y Continuar viendo lo referencian
 * dentro de su `payloadJson`. No se valida esa referencia de forma cruzada al restaurar — ni aquí
 * ni en el orquestador — porque `UserSavedContentReconciler` ya resuelve/limpia esas entradas por
 * contenido tras cada sincronización de playlists, que es exactamente lo que ocurre después de
 * restaurar un backup (las playlists restauradas no tienen caché de catálogo hasta que se
 * sincronizan). Reimplementar esa comprobación aquí solo duplicaría lógica ya existente y correría
 * en el momento equivocado (antes de que exista caché con la que comparar).
 */
class PlaylistsBackupHandler(
    private val playlistDao: PlaylistDao
) : BackupModuleHandler<List<PlaylistDto>, List<PlaylistDto>> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.TRAMA_DATABASE

    override fun toJson(raw: List<PlaylistDto>): Any = PlaylistJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<List<PlaylistDto>> {
        val json = value as? JSONArray ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "playlists", "Expected a JSON array"))
        )
        return PlaylistJson.deserialize(json)
    }

    override suspend fun export(): List<PlaylistDto> =
        playlistDao.getAll().map { it.toDto() }

    override fun validate(raw: List<PlaylistDto>): ValidationResult<List<PlaylistDto>> {
        val errors = mutableListOf<ValidationError>()

        val duplicateIds = raw.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        if (duplicateIds.isNotEmpty()) {
            errors += ValidationError(MODULE_ID, "id", "Duplicate playlist ids: $duplicateIds")
        }

        raw.forEachIndexed { index, dto ->
            val prefix = "[$index]"
            if (dto.name.isBlank()) {
                errors += ValidationError(MODULE_ID, "$prefix.name", "name must not be blank")
            }
            if (dto.type !in PLAYLIST_TYPE_VALUES) {
                errors += ValidationError(MODULE_ID, "$prefix.type", "Unknown playlist type '${dto.type}'")
            }
            if (dto.outputFormat != null && dto.outputFormat !in OUTPUT_FORMAT_VALUES) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.outputFormat", "Unknown output format '${dto.outputFormat}'"
                )
            }
            if (dto.catchupType !in CATCHUP_TYPE_VALUES) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.catchupType", "Unknown catchup type '${dto.catchupType}'"
                )
            }
            if (dto.logoPriority !in LOGO_PRIORITY_VALUES) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.logoPriority", "Unknown logo priority '${dto.logoPriority}'"
                )
            }
            if (dto.position < 0) {
                errors += ValidationError(MODULE_ID, "$prefix.position", "position must not be negative")
            }
            if (dto.catchupDurationDays < 0) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.catchupDurationDays", "catchupDurationDays must not be negative"
                )
            }
            if (dto.catchupOffsetSeconds < 0) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.catchupOffsetSeconds", "catchupOffsetSeconds must not be negative"
                )
            }
            // 0 = "Actualizar al abrir la app" (PlaylistUpdatePolicy.ON_APP_OPEN_HOURS): es un valor válido.
            if (dto.updateIntervalHours != null && dto.updateIntervalHours < 0) {
                errors += ValidationError(
                    MODULE_ID, "$prefix.updateIntervalHours", "updateIntervalHours must not be negative when present"
                )
            }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: List<PlaylistDto>) {
        playlistDao.replaceAll(data.map { it.toEntity() })
    }

    private companion object {
        val PLAYLIST_TYPE_VALUES = PlaylistType.entries.map { it.name }.toSet()
        val OUTPUT_FORMAT_VALUES = OutputFormat.entries.map { it.name }.toSet()
        val CATCHUP_TYPE_VALUES = CatchupType.entries.map { it.name }.toSet()
        val LOGO_PRIORITY_VALUES = LogoPriority.entries.map { it.name }.toSet()
    }
}

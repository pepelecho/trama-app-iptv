package com.trama.trama.backup.pipeline

import androidx.room.withTransaction
import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleRegistry
import com.trama.trama.backup.modules.playlists.PLAYLISTS_MODULE_ID
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.database.UserSettingsDatabase

/**
 * Todo o nada DENTRO de cada base de datos (una transacción Room real por base). Entre
 * `TramaDatabase` y `UserSettingsDatabase` NO hay una transacción atómica real: son conexiones
 * SQLite independientes y Room no ofrece nada que las abarque a la vez. La estrategia aquí es
 * "mejor esfuerzo": se hace commit de `TramaDatabase` primero y, solo si tuvo éxito, se hace commit
 * de `UserSettingsDatabase`. Queda una ventana residual de milisegundos entre ambos commits en la
 * que un fallo catastrófico exacto en ese instante dejaría una restauración parcial. Es un riesgo
 * residual real y documentado, no un descuido — ver diseño acordado antes de esta fase.
 */
class RestoreCoordinator(
    private val registry: BackupModuleRegistry,
    private val tramaDatabase: TramaDatabase,
    private val userSettingsDatabase: UserSettingsDatabase
) {
    /**
     * Devuelve los ids de playlist cuya caché de catálogo (channels/movies/series/episodes, en
     * `TramaDatabase`) queda potencialmente obsoleta y debe purgarse: `playlistId` se guarda por
     * valor en todo el proyecto (nunca hay FK), y `playlists` usa autogenerate, así que un id
     * restaurado casi siempre coincide con el id que ya tenía OTRA playlist local antes de
     * restaurar — su caché local seguiría viva pero ya no correspondería a ese id (canales "no
     * disponibles", categorías mezcladas). Se devuelven tanto los ids que existían ANTES de
     * restaurar (su fila `playlists` ha desaparecido/cambiado) como los que existen DESPUÉS
     * (su caché local, si la había, es de otra lista). El llamador decide cómo y cuándo limpiar
     * esa caché — este coordinador solo conoce Room, no el resto del pipeline de catálogo.
     */
    suspend fun restore(moduleData: Map<String, Any?>, moduleIdsToRestore: Set<String> = moduleData.keys): Set<Long> {
        val targets = moduleIdsToRestore.filter { it in moduleData }

        val tramaTargets = targets.filter {
            registry.get(it)?.databaseScope == BackupDatabaseScope.TRAMA_DATABASE
        }
        val userSettingsTargets = targets.filter {
            registry.get(it)?.databaseScope == BackupDatabaseScope.USER_SETTINGS_DATABASE
        }

        val restoringPlaylists = PLAYLISTS_MODULE_ID in tramaTargets
        val previousPlaylistIds = if (restoringPlaylists) {
            tramaDatabase.playlistDao().getAll().map { it.id }.toSet()
        } else {
            emptySet()
        }

        CatalogDebugLog.restore(
            "coordinator START tramaTargets=$tramaTargets userSettingsTargets=$userSettingsTargets " +
                "previousPlaylistIds=$previousPlaylistIds"
        )
        if (tramaTargets.isNotEmpty()) {
            val startedAt = CatalogDebugLog.now()
            tramaDatabase.withTransaction {
                for (id in tramaTargets) {
                    registry.get(id)?.restoreAny(moduleData[id])
                }
            }
            CatalogDebugLog.restore("TramaDatabase transaction committed durationMs=${CatalogDebugLog.elapsedMs(startedAt)}")
        }
        if (userSettingsTargets.isNotEmpty()) {
            val startedAt = CatalogDebugLog.now()
            userSettingsDatabase.withTransaction {
                for (id in userSettingsTargets) {
                    registry.get(id)?.restoreAny(moduleData[id])
                }
            }
            CatalogDebugLog.restore("UserSettingsDatabase transaction committed durationMs=${CatalogDebugLog.elapsedMs(startedAt)}")
        }

        if (!restoringPlaylists) return emptySet()
        val newPlaylistIds = tramaDatabase.playlistDao().getAll().map { it.id }.toSet()
        return previousPlaylistIds + newPlaylistIds
    }
}

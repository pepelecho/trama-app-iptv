package com.trama.trama.backup

import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.BackupModuleRegistry
import com.trama.trama.backup.pipeline.BackupReadResult
import com.trama.trama.backup.pipeline.BackupReader
import com.trama.trama.backup.pipeline.BackupWriter
import com.trama.trama.backup.pipeline.RestoreCoordinator
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.database.UserSettingsDatabase

/**
 * Punto de entrada único del sistema de Backup y Restauración de Trama.
 *
 * `createBackup()`/`readBackup()` no tocan la base de datos (solo criptografía + serialización);
 * `restoreBackup()` sí, y es la única operación que escribe. Separar lectura/validación de
 * escritura es lo que permite rechazar un archivo completo sin haber tocado nada — y también lo
 * que hace posible la restauración selectiva: `readBackup()` valida todos los módulos que
 * reconoce, pero `restoreBackup()` puede recibir un subconjunto de `moduleIdsToRestore`.
 */
class BackupManager(
    moduleHandlers: List<BackupModuleHandler<*, *>>,
    tramaVersionName: String,
    tramaDatabase: TramaDatabase,
    userSettingsDatabase: UserSettingsDatabase,
    sourcePlatform: String? = null
) {

    val moduleRegistry: BackupModuleRegistry = BackupModuleRegistry().apply {
        moduleHandlers.forEach(::register)
    }

    private val writer = BackupWriter(moduleRegistry, tramaVersionName, sourcePlatform)
    private val reader = BackupReader(moduleRegistry)
    private val restoreCoordinator = RestoreCoordinator(moduleRegistry, tramaDatabase, userSettingsDatabase)

    suspend fun createBackup(): ByteArray = writer.write()

    fun readBackup(bytes: ByteArray): BackupReadResult = reader.read(bytes)

    /** Devuelve los ids de playlist cuya caché de catálogo local debe purgarse tras el restore
     * (vacío si el módulo `playlists` no formaba parte de esta restauración). Ver [RestoreCoordinator.restore]. */
    suspend fun restoreBackup(
        moduleData: Map<String, Any?>,
        moduleIdsToRestore: Set<String> = moduleData.keys
    ): Set<Long> = restoreCoordinator.restore(moduleData, moduleIdsToRestore)
}

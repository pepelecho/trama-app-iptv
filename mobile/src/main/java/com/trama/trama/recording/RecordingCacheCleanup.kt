package com.trama.trama.recording

import android.content.Context
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.repository.RecordingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Limpieza de temporales y huérfanos de grabación en `cacheDir` tras una grabación interrumpida,
 * un crash o un cierre abrupto del proceso.
 *
 * Se ejecuta **una sola vez por proceso**, en IO, y SIEMPRE **después** de
 * [RecordingRecovery.recoverInterrupted] — que reclasifica las filas `RECORDING` de una grabación
 * ya muerta —, de modo que aquí "no hay grabación en curso" sea fiable incluso tras un crash.
 *
 * **NUNCA toca:**
 *  - grabaciones CONSERVADAS: viven en el SAF tree / SMB, **fuera** de `cacheDir`.
 *  - temporales de una grabación EN CURSO (fila `RECORDING`, o `RecordingService` en ejecución).
 *  - copias de reproducción con grabación asociada, o pinneadas (en reproducción ahora mismo).
 *
 * Solo actúa sobre:
 *  - `cacheDir/recording_hls_raw.ts` y `recording_hls_remux.ts` (temporales HLS de nombre fijo;
 *    `FfmpegHlsRecorder` los borra al inicio de cualquier grabación nueva, así que borrarlos
 *    cuando no hay grabación activa no tiene ningún riesgo).
 *  - `cacheDir/backup_import_*.tmp` (temporales de restauración de backup por SMB).
 *  - `cacheDir/recordings/recording_<id>_*` cuyo `<id>` ya no tiene fila en `recordingDao`
 *    (grabación borrada) y no está pinneado.
 */
object RecordingCacheCleanup {

    private const val TAG = "RecordingCacheCleanup"

    private val alreadyRan = AtomicBoolean(false)

    private val HLS_TEMP_NAMES = setOf("recording_hls_raw.ts", "recording_hls_remux.ts")
    private const val BACKUP_IMPORT_PREFIX = "backup_import_"

    // recording_<id>_<nombre>  — ver RecordingPlaybackResolver.cacheFileFor()
    private val PLAYBACK_COPY_ID = Regex("""^recording_(\d+)_""")

    /**
     * @return bytes liberados. `0` si ya se ejecutó en este proceso o no había nada que limpiar.
     */
    suspend fun run(
        context: Context,
        recordingRepository: RecordingRepository,
        recordingPlaybackResolver: RecordingPlaybackResolver
    ): Long = withContext(Dispatchers.IO) {
        if (!alreadyRan.compareAndSet(false, true)) return@withContext 0L

        val cacheDir = context.cacheDir ?: return@withContext 0L
        val recordingActive = isRecordingActive(context, recordingRepository)

        var freed = 0L
        var count = 0

        fun deleteFile(file: File) {
            if (!file.isFile) return
            val length = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                freed += length
                count++
            }
        }

        // 1) Temporales HLS (raíz de cacheDir). Solo si NO hay grabación activa: podrían
        //    pertenecer a una grabación en curso que esté escribiendo en ellos ahora mismo.
        if (!recordingActive) {
            HLS_TEMP_NAMES.forEach { deleteFile(File(cacheDir, it)) }
        }

        // 2) Temporales de importación de backup: si existen al arrancar, son huérfanos
        //    (una restauración es una acción de usuario en primer plano, nunca al arranque en frío).
        runCatching {
            cacheDir.listFiles { _, name -> name.startsWith(BACKUP_IMPORT_PREFIX) }
        }.getOrNull()?.forEach { deleteFile(it) }

        // 3) Copias de reproducción SIN grabación asociada (grabación borrada) y no pinneadas.
        //    Las copias de grabaciones vivas (aunque estén en cacheDir) NO se tocan — son
        //    re-materializables y su gestión por LRU es trabajo de un checkpoint posterior.
        val recordingsDir = File(cacheDir, "recordings")
        if (recordingsDir.isDirectory) {
            runCatching { recordingsDir.listFiles() }.getOrNull()?.forEach { file ->
                if (!file.isFile) return@forEach
                val id = PLAYBACK_COPY_ID.find(file.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: return@forEach // nombre no reconocido -> no tocar
                if (recordingPlaybackResolver.isPlaybackPinned(id)) return@forEach // en reproducción
                val row = runCatching { recordingRepository.getById(id) }.getOrNull()
                if (row == null) deleteFile(file) // grabación ya no existe -> copia huérfana
            }
        }

        if (count > 0) {
            TramaLog.d(TAG, "Huérfanos de grabación limpiados: $count ficheros, $freed bytes (recordingActive=$recordingActive)")
        }
        freed
    }

    private suspend fun isRecordingActive(
        context: Context,
        recordingRepository: RecordingRepository
    ): Boolean = RecordingActivityCheck.isRecordingActive(context, recordingRepository)
}

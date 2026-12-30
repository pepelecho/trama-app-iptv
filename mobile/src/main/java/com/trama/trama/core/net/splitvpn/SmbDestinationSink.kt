package com.trama.trama.core.net.splitvpn

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.trama.trama.recording.RecordingSmbConfig
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * Ficheros de `inbox` que Trama puede limpiar. La antigüedad se mide contra el reloj DEL SERVIDOR
 * (la última escritura de la carpeta, que incluye el lote que se acaba de subir), no contra el del
 * dispositivo: un televisor con la hora mal puesta no puede borrar lotes recientes.
 *
 *  - `.tmp` (subida interrumpida, nadie más lo va a completar): a los [tmpMs] (7 días).
 *  - `.jsonl` = lote PENDIENTE de procesar por el sincronizador: Trama NO lo borra a los 7 días
 *    (Windows aún puede necesitarlo, p. ej. si estuvo apagado). Solo se descarta como abandonado a
 *    los [abandonedBatchMs] (30 días), cuando ya no hay sincronizador y sus eventos son inservibles.
 *  - Cualquier otra entrada (`.`, `..`, otros ficheros) solo sirve de referencia de reloj.
 */
internal fun staleInboxNames(
    entries: List<Pair<String, Long>>,
    tmpMs: Long,
    abandonedBatchMs: Long
): List<String> {
    val reference = entries.maxOfOrNull { it.second } ?: return emptyList()
    return entries.filter { (name, written) ->
        when {
            name.endsWith(".tmp") -> written < reference - tmpMs
            name.endsWith(".jsonl") -> written < reference - abandonedBatchMs
            else -> false
        }
    }.map { it.first }
}

/** Destino de un lote de líneas. Separado para poder probar el [DestinationRecorder] sin SMB. */
fun interface DestinationSink {
    /** Entrega atómica: o el lote queda completo en destino o no queda visible. */
    fun deliver(batchName: String, content: ByteArray): Result<Unit>
}

/**
 * Entrega por SMB (smbj 0.13.0, la misma librería y la misma configuración que ya usan las
 * grabaciones: sin credenciales nuevas en el APK).
 *
 * **Por qué un fichero por lote y no `append` a un único `trama-destinos.jsonl`:** el Streamer y el
 * Pixel escribirían a la vez sobre el mismo fichero; SMB no ofrece un `append` atómico entre
 * clientes (dos escritores calculan el mismo offset y uno pisa al otro). Cada lote se escribe como
 * `<carpeta>/inbox/<lote>.tmp` y solo al terminar se renombra a `.jsonl`; el sincronizador de Windows
 * (único escritor) lo incorpora a `trama-destinos.jsonl` y lo mueve a `processed/`. Un lote a medias
 * nunca tiene extensión `.jsonl`, y reintentar el mismo lote (mismo nombre) es idempotente.
 */
class SmbDestinationSink(
    private val configProvider: () -> RecordingSmbConfig?,
    private val folder: String
) : DestinationSink {

    override fun deliver(batchName: String, content: ByteArray): Result<Unit> = runCatching {
        val config = configProvider() ?: error("SMB sin configurar")
        val smbConfig = SmbConfig.builder()
            .withTimeout(10, TimeUnit.SECONDS)
            .withSoTimeout(10, TimeUnit.SECONDS)
            .build()
        val client = SMBClient(smbConfig)
        try {
            client.connect(config.host).use { connection ->
                val auth = AuthenticationContext(
                    config.username.orEmpty(),
                    config.password?.toCharArray() ?: CharArray(0),
                    ""
                )
                connection.authenticate(auth).use { session ->
                    (session.connectShare(config.share) as DiskShare).use { share ->
                        val inbox = "$folder\\inbox"
                        ensureDir(share, folder)
                        ensureDir(share, inbox)
                        val finalPath = "$inbox\\$batchName.jsonl"
                        // Reintento de un lote que ya llegó: nada que hacer.
                        if (share.fileExists(finalPath)) return@runCatching
                        val tmpPath = "$inbox\\$batchName.tmp"
                        share.openFile(
                            tmpPath,
                            // DELETE es necesario para poder renombrar sobre el mismo handle.
                            EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                            null,
                            EnumSet.noneOf(SMB2ShareAccess::class.java),
                            SMB2CreateDisposition.FILE_OVERWRITE_IF,
                            null
                        ).use { file ->
                            file.write(content, 0L)
                            file.rename(finalPath, false)
                        }
                        purgeStale(share, inbox)
                    }
                }
            }
        } finally {
            runCatching { client.close() }
        }
    }

    /**
     * Limpieza de la carpeta compartida: `.tmp` huérfanos a 7 días y lotes abandonados a 30. Si el sincronizador no corre,
     * `inbox` no crece para siempre; los lotes pendientes nunca se borran antes. Solo toca `.jsonl`/`.tmp` de esta
     * carpeta según [staleInboxNames]; cualquier fallo se ignora (no es crítico).
     */
    private fun purgeStale(share: DiskShare, inbox: String) {
        runCatching {
            val entries = share.list(inbox).map { it.fileName to it.lastWriteTime.toEpochMillis() }
            for (name in staleInboxNames(entries, TimeUnit.DAYS.toMillis(TMP_RETENTION_DAYS), TimeUnit.DAYS.toMillis(ABANDONED_BATCH_DAYS))) {
                runCatching { share.rm("$inbox\\$name") }
            }
        }
    }

    private fun ensureDir(share: DiskShare, path: String) {
        if (!share.folderExists(path)) share.mkdir(path)
    }

    private companion object {
        const val TMP_RETENTION_DAYS = 7L
        const val ABANDONED_BATCH_DAYS = 30L
    }
}

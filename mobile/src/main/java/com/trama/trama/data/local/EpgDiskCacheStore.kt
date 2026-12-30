package com.trama.trama.data.local

import android.content.Context
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgLoader
import com.trama.trama.data.local.cache.CacheManager
import com.trama.trama.data.epg.XmlTvParseOptions
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.epg.XmlTvDocument
import org.json.JSONObject
import java.io.File

class EpgDiskCacheStore(
    context: Context,
    private val epgLoader: EpgLoader,
    private val cacheManager: CacheManager? = null
) {

    private val cacheDir: File = File(context.filesDir, "epg_cache").apply { mkdirs() }

    /**
     * Metadatos del último payload promovido. Los campos añadidos en la Etapa 1 son opcionales
     * en el JSON (un fichero de metadatos anterior sigue leyéndose): `etag`/`lastModified` son
     * los validadores HTTP para la petición condicional; `timeShiftMinutes` el desfase con el que
     * se ingirió (si cambia, un 304 no vale: hay que reingerir); `committedFetchStartedAt` el
     * sello del intento que promovió (protección contra descargas obsoletas, ver
     * `EpgIngestPipeline`).
     */
    data class CacheMetadata(
        val fetchedAt: Long,
        val sourceUrl: String,
        val etag: String? = null,
        val lastModified: String? = null,
        val timeShiftMinutes: Int? = null,
        val committedFetchStartedAt: Long? = null
    )

    data class CachedEpgEntry(
        val document: XmlTvDocument,
        val meta: CacheMetadata
    )

    /**
     * Historial de rechazos consecutivos ([EpgIngestValidator.Verdict.Reject]) de una fuente,
     * para que [com.trama.trama.data.repository.EpgUpdatePolicy] pueda aplicar un backoff a
     * fuentes que descargan correctamente pero cuyo documento nunca es válido (p. ej. un XMLTV
     * sin canales) -- sin esto, una fuente así reintenta la descarga completa en cada arranque
     * real de la app para siempre, aunque nunca vaya a tener éxito. Independiente de
     * [CacheMetadata]: un rechazo nunca llega a tener `.payload`, así que no puede vivir en el
     * metadato del último payload promovido.
     */
    data class RejectionState(val consecutiveRejections: Int, val lastAttemptAt: Long)

    /**
     * Marca de tiempo del último fetch, para decidir si toca refrescar ([EpgUpdatePolicy],
     * [com.trama.trama.data.repository.TvEpgService.refreshDueSources]) -- SOLO lee el pequeño
     * JSON de metadatos, nunca el payload. Antes reutilizaba [readCacheEntry] (que parsea el
     * XMLTV completo desde disco Y dispara un volcado completo a Room vía
     * [com.trama.trama.data.epg.EpgRoomMirror]) solo para leer un campo -- con varias fuentes EPG
     * activas, eso repetía el parseo/reindexado completo en CADA comprobación de "¿toca
     * refrescar?" (p. ej. en cada arranque de la app), incluso cuando la respuesta iba a ser que
     * no tocaba todavía.
     */
    fun lastFetchedAt(source: EpgSourceEntity): Long? {
        if (source.cacheRetentionHours <= 0) return null
        val meta = readMetadata(source.id) ?: return null
        if (!isMetadataValid(source, meta)) return null
        return meta.fetchedAt
    }

    suspend fun readCacheEntry(source: EpgSourceEntity): CachedEpgEntry? {
        if (source.cacheRetentionHours <= 0) return null

        readMetadata(source.id)?.let { meta ->
            if (!isMetadataValid(source, meta)) return null
            val payload = payloadFile(source.id)
            if (!payload.isFile) return null
            return runCatching {
                CachedEpgEntry(
                    document = epgLoader.loadCachedPayload(
                        cacheFile = payload,
                        options = XmlTvParseOptions.forSource(source)
                    ),
                    meta = meta
                )
            }.onFailure { error ->
                TramaLog.w(TAG, "No se pudo leer caché EPG ${source.id}", error)
                delete(source.id)
            }.getOrNull()
        }

        return null
    }

    fun payloadFile(sourceId: Long): File = File(cacheDir, "$sourceId.payload")

    fun writeMetadata(source: EpgSourceEntity) {
        if (source.cacheRetentionHours <= 0) return
        val payload = payloadFile(source.id)
        if (!payload.isFile) return
        writeMetadataFile(
            source.id,
            CacheMetadata(fetchedAt = System.currentTimeMillis(), sourceUrl = source.url.trim())
        )
    }

    fun delete(sourceId: Long) {
        val payload = payloadFile(sourceId)
        val meta = metaFile(sourceId)
        payload.delete()
        meta.delete()
        cacheManager?.onFileDeleted(payload)
        cacheManager?.onFileDeleted(meta)
    }

    fun notifyPayloadWritten(sourceId: Long) {
        cacheManager?.onFileWritten(payloadFile(sourceId))
    }

    // ------------------------------------------------------------------------------------
    // Reestructuración de la guía, Etapa 1: soporte de la ingesta por staging
    // (`EpgIngestPipeline`). El `.payload` se conserva tal cual (sigue formando parte del
    // comportamiento de CacheManager); lo nuevo es el fichero temporal único por intento, los
    // metadatos ampliados y la limpieza de temporales huérfanos.
    // ------------------------------------------------------------------------------------

    /**
     * Fichero temporal ÚNICO por intento de descarga: dos intentos sobre la misma fuente que se
     * solapen (dos instancias, o un llamador fuera del mutex del pipeline) nunca escriben el
     * mismo fichero. Antes había un único `<id>.payload.part` compartido.
     */
    fun newPartFile(sourceId: Long): File =
        File.createTempFile("epg-$sourceId-", PART_SUFFIX, cacheDir)

    /** Metadatos del último payload promovido de [source], solo si corresponden a su URL actual. */
    fun committedMetadata(source: EpgSourceEntity): CacheMetadata? {
        if (source.cacheRetentionHours <= 0) return null
        val meta = readMetadata(source.id) ?: return null
        if (meta.sourceUrl != source.url.trim()) {
            delete(source.id)
            return null
        }
        return meta
    }

    /** Sello del intento que promovió por última vez (ver `EpgIngestPipeline`). */
    fun lastCommittedFetchStartedAt(source: EpgSourceEntity): Long? =
        committedMetadata(source)?.committedFetchStartedAt

    /**
     * Promoción en disco tras el swap en Room: el temporal pasa a ser el `.payload` (reemplazo
     * atómico por rename cuando el sistema de ficheros lo permite) y se escriben los metadatos
     * completos. Con retención ≤ 0 no se conserva nada en disco (misma regla que
     * [writeMetadata]): el temporal se borra y los restos anteriores también. Room ya tiene los
     * datos; el `.payload` no es necesario para leer la guía.
     */
    fun commitPayload(
        source: EpgSourceEntity,
        partFile: File,
        validators: EpgLoader.PayloadValidators?,
        fetchStartedAt: Long,
        committedAt: Long
    ) {
        if (source.cacheRetentionHours <= 0) {
            partFile.delete()
            delete(source.id)
            return
        }
        val payload = payloadFile(source.id)
        try {
            if (payload.exists()) payload.delete()
            if (!partFile.renameTo(payload)) {
                partFile.copyTo(payload, overwrite = true)
                partFile.delete()
            }
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudo promover el payload EPG ${source.id}", e)
            partFile.delete()
            return
        }
        writeMetadataFile(
            source.id,
            CacheMetadata(
                fetchedAt = committedAt,
                sourceUrl = source.url.trim(),
                etag = validators?.etag,
                lastModified = validators?.lastModified,
                timeShiftMinutes = source.timeShift,
                committedFetchStartedAt = fetchStartedAt
            )
        )
        cacheManager?.onFileWritten(payload)
    }

    /**
     * 304 Not Modified: el contenido no cambió, así que solo se renueva `fetchedAt` (reinicia el
     * intervalo de actualización) conservando validadores, desfase y sello.
     */
    fun touchFetchedAt(source: EpgSourceEntity, nowMs: Long) {
        val meta = committedMetadata(source) ?: return
        if (!payloadFile(source.id).isFile) return
        writeMetadataFile(source.id, meta.copy(fetchedAt = nowMs))
    }

    /**
     * Limpieza al arrancar: temporales de descarga de un proceso anterior que murió a mitad.
     * `CacheManager` no clasifica los `.part` (solo `.payload`/`.meta.json`), así que sin esto
     * se acumularían para siempre. Devuelve cuántos se borraron.
     */
    fun cleanOrphanParts(): Int {
        val parts = cacheDir.listFiles { file -> file.isFile && file.name.endsWith(PART_SUFFIX) }
            ?: return 0
        var deleted = 0
        parts.forEach { if (it.delete()) deleted++ }
        return deleted
    }

    private fun writeMetadataFile(sourceId: Long, metadata: CacheMetadata) {
        try {
            val meta = metaFile(sourceId)
            val json = JSONObject().apply {
                put(KEY_FETCHED_AT, metadata.fetchedAt)
                put(KEY_SOURCE_URL, metadata.sourceUrl)
                metadata.etag?.let { put(KEY_ETAG, it) }
                metadata.lastModified?.let { put(KEY_LAST_MODIFIED, it) }
                metadata.timeShiftMinutes?.let { put(KEY_TIME_SHIFT, it) }
                metadata.committedFetchStartedAt?.let { put(KEY_COMMITTED_FETCH_STARTED_AT, it) }
            }.toString()
            cacheManager?.pin(meta)?.use { meta.writeText(json) } ?: meta.writeText(json)
            cacheManager?.onFileWritten(meta)
        } catch (e: Exception) {
            TramaLog.w(TAG, "No se pudo escribir metadatos EPG $sourceId", e)
        }
    }

    private fun readMetadata(sourceId: Long): CacheMetadata? {
        val file = metaFile(sourceId)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText())
            CacheMetadata(
                fetchedAt = root.getLong(KEY_FETCHED_AT),
                sourceUrl = root.getString(KEY_SOURCE_URL),
                etag = root.optString(KEY_ETAG, "").takeIf { it.isNotBlank() },
                lastModified = root.optString(KEY_LAST_MODIFIED, "").takeIf { it.isNotBlank() },
                timeShiftMinutes = if (root.has(KEY_TIME_SHIFT)) root.getInt(KEY_TIME_SHIFT) else null,
                committedFetchStartedAt = if (root.has(KEY_COMMITTED_FETCH_STARTED_AT)) {
                    root.getLong(KEY_COMMITTED_FETCH_STARTED_AT)
                } else {
                    null
                }
            )
        }.getOrNull()
    }

    private fun isMetadataValid(source: EpgSourceEntity, meta: CacheMetadata): Boolean {
        if (meta.sourceUrl != source.url.trim()) {
            delete(source.id)
            return false
        }
        val maxAgeMs = source.cacheRetentionHours * 3_600_000L
        return System.currentTimeMillis() - meta.fetchedAt <= maxAgeMs
    }

    /** Estado actual de rechazos consecutivos de [sourceId], o `null` si nunca se ha rechazado. */
    fun rejectionState(sourceId: Long): RejectionState? {
        val file = rejectFile(sourceId)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText())
            RejectionState(
                consecutiveRejections = root.getInt(KEY_CONSECUTIVE_REJECTIONS),
                lastAttemptAt = root.getLong(KEY_LAST_ATTEMPT_AT)
            )
        }.getOrNull()
    }

    /** Registra un nuevo rechazo, incrementando la racha sobre la última guardada. */
    fun recordRejection(sourceId: Long, nowMs: Long) {
        val previous = rejectionState(sourceId)?.consecutiveRejections ?: 0
        runCatching {
            val json = JSONObject().apply {
                put(KEY_CONSECUTIVE_REJECTIONS, previous + 1)
                put(KEY_LAST_ATTEMPT_AT, nowMs)
            }.toString()
            rejectFile(sourceId).writeText(json)
        }.onFailure { e -> TramaLog.w(TAG, "No se pudo registrar el rechazo EPG $sourceId", e) }
    }

    /** Corta la racha de rechazos: la fuente volvió a descargar/validar correctamente. */
    fun clearRejectionState(sourceId: Long) {
        rejectFile(sourceId).delete()
    }

    private fun rejectFile(sourceId: Long): File = File(cacheDir, "$sourceId.reject.json")

    private fun metaFile(sourceId: Long): File = File(cacheDir, "$sourceId.meta.json")

    companion object {
        private const val TAG = "EpgDiskCacheStore"
        private const val KEY_FETCHED_AT = "fetchedAt"
        private const val KEY_SOURCE_URL = "sourceUrl"
        private const val KEY_ETAG = "etag"
        private const val KEY_LAST_MODIFIED = "lastModified"
        private const val KEY_TIME_SHIFT = "timeShiftMinutes"
        private const val KEY_COMMITTED_FETCH_STARTED_AT = "committedFetchStartedAt"
        private const val KEY_CONSECUTIVE_REJECTIONS = "consecutiveRejections"
        private const val KEY_LAST_ATTEMPT_AT = "lastAttemptAt"
        private const val PART_SUFFIX = ".part"
    }
}

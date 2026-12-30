package com.trama.trama.data.epg

import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.analysis.CatalogTitleNormalizer
import com.trama.trama.data.local.EpgDiskCacheStore
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.dao.EpgProgrammeStagingDao
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgProgrammeStagingEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvProgramme
import com.trama.trama.data.repository.EpgUpdatePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipException

/**
 * Reestructuración de la guía, Etapa 1: pipeline de actualización de UNA fuente EPG.
 *
 * ```
 *  ¿toca? → descarga a temporal único (o 304) → staging por lotes → validación
 *         → ¿obsoleta? → swap atómico → activo → payload/metadatos en disco
 * ```
 *
 * Garantías (todas demostradas en `EpgIngestPipelineTest`):
 *  - La guía nunca ve la fuente vacía ni a medias: la escritura pesada va a
 *    `epg_programmes_staging`, que nadie lee; los lectores de `epg_programmes` ven los datos
 *    anteriores hasta el commit de la transacción de promoción y los nuevos después.
 *  - Un documento inválido, truncado, vacío, sin canales o con rango incoherente no toca los
 *    datos activos ([EpgIngestValidator]); el staging del intento y el temporal se borran.
 *  - Cobertura POR CANAL: dentro de `[MIN(startTime), MAX(endTime))` de cada canal presente el
 *    feed es autoritativo (fantasmas y reprogramaciones fuera); fuera de ese rango, y en los
 *    canales ausentes del feed, no se toca nada (`EpgProgrammeStagingDao.deleteActiveCoveredByIngest`).
 *  - Concurrencia: mutex por fuente alrededor de descarga + staging + swap (fuentes distintas en
 *    paralelo); temporal único por intento; staging aislado por `ingestToken`; y sello
 *    `committedFetchStartedAt` en los metadatos como defensa contra un intento antiguo que
 *    termine después de uno más reciente aunque no comparta el mutex (otra instancia).
 *  - Petición condicional (`If-None-Match`/`If-Modified-Since`) SOLO si Room tiene programas
 *    de la fuente y el `timeShift` con el que se ingirió coincide con el actual; un 304 no
 *    parsea ni toca programas, renueva `fetchedAt` y purga por retención.
 *  - Nunca hay más de [EpgIngestConfig.batchSize] programas en memoria: el parser es streaming
 *    ([XmlTvParser.stream]) y solo canales y alias (pequeños) se conservan hasta el swap.
 *  - Retención ≤ 0: se ingiere igual (antes esas fuentes nunca escribían en Room), sin purga y
 *    sin conservar payload ni metadatos en disco.
 *
 * No publica señales a la UI ni hace matching: lo orquesta `TvEpgService` (matching proactivo
 * y `EpgDataVersion.bump()` solo tras [Result.Promoted]), porque ambas cosas son por playlist
 * y este pipeline es por fuente. Sustituye a `EpgRoomMirror`, que queda sin llamadores.
 *
 * Deuda / limitaciones conocidas de la Etapa 1 (documentadas a propósito, no corregir sin plan):
 *  - Cambio de `timeShift`: la reingesta desplaza la cobertura, así que las filas antiguas que
 *    quedan justo en los bordes (p. ej. la que termina exactamente en el nuevo `minStart`) no
 *    solapan y se conservan hasta que la retención o el siguiente feed las retiren. Dentro de la
 *    cobertura todo se sustituye. Ver `EpgIngestPipelineTest` ("no envía condicionales si cambió
 *    el timeShift").
 *  - Retención ≤ 0: no se guardan metadatos en disco, así que esas fuentes no tienen petición
 *    condicional (304) ni guardia anti-obsoletos ENTRE INSTANCIAS/procesos; el mutex por fuente
 *    sigue serializando los intentos dentro del proceso.
 *  - La atomicidad del swap se ha demostrado en JVM (Robolectric, Room en memoria, UNA conexión
 *    SQLite): un lector con snapshot en transacción nunca ve mezcla. El modo WAL real del
 *    dispositivo (lectores concurrentes durante la transacción de escritura) no se ejercita en
 *    esos tests; se valida en dispositivo con la guía abierta durante un refresco.
 */
class EpgIngestPipeline(
    private val database: RoomDatabase,
    private val epgChannelDao: EpgChannelDao,
    private val epgAliasDao: EpgAliasDao,
    private val epgProgrammeDao: EpgProgrammeDao,
    private val stagingDao: EpgProgrammeStagingDao,
    private val fetcher: EpgPayloadFetcher,
    private val diskCache: EpgDiskCacheStore,
    private val config: EpgIngestConfig = EpgIngestConfig(),
    private val clock: () -> Long = System::currentTimeMillis
) {

    sealed class Result {
        /** Datos nuevos promovidos a la tabla activa: el ÚNICO resultado que cambia la guía. */
        data class Promoted(
            val programmes: Int,
            val channels: Int,
            val replacedActive: Int,
            val warnings: List<String>
        ) : Result()

        /** El servidor respondió 304: nada que parsear, `fetchedAt` renovado. */
        object NotModified : Result()

        /** Sin `force` y el intervalo de actualización de la fuente aún no ha vencido. */
        object NotDue : Result()

        /** Otro intento de la misma fuente promovió después de pedirse este: no se repite la descarga. */
        object AlreadyFresh : Result()

        /** Fuente deshabilitada o sin URL: no se intenta nada. */
        data class Skipped(val reason: String) : Result()

        /** Documento descargado pero inválido/vacío/truncado: los datos activos no se han tocado. */
        data class Rejected(val reason: String) : Result()

        /** Descarga válida pero más antigua que la última promovida: descartada sin tocar nada. */
        data class Discarded(val reason: String) : Result()

        /** Fallo de red, E/S o escritura; [retryable] indica si merece reintento del worker. */
        data class Failed(val message: String, val retryable: Boolean) : Result()
    }

    private val sourceMutexes = ConcurrentHashMap<Long, Mutex>()

    /**
     * Gancho SOLO para tests: se invoca con el staging ya validado y ANTES de la transacción de
     * promoción, para observar que los datos activos siguen intactos mientras el staging está
     * lleno, o para sincronizar dos ingestas. Debe quedar `null` en producción.
     */
    internal var beforeSwapHook: (suspend (sourceId: Long, ingestToken: Long) -> Unit)? = null

    /**
     * Actualiza [source]. Con [force] se ignora el intervalo de actualización (refresco manual,
     * precarga de una fuente recién añadida); sin él solo se descarga si [EpgUpdatePolicy] dice
     * que toca. En ambos casos la petición es condicional cuando procede.
     */
    suspend fun refresh(
        source: EpgSourceEntity,
        userAgent: String?,
        force: Boolean,
        /** La comprobación viene de abrir la app (cuenta para "Actualizar al abrir la app"). */
        onAppLaunch: Boolean = false
    ): Result =
        withContext(Dispatchers.IO) {
            if (!source.enabled) return@withContext Result.Skipped("Fuente deshabilitada")
            if (source.url.isBlank()) return@withContext Result.Skipped("Fuente sin URL")
            if (!force && !EpgUpdatePolicy.shouldRefresh(
                    source,
                    diskCache.lastFetchedAt(source),
                    diskCache.rejectionState(source.id),
                    onAppLaunch
                )
            ) {
                return@withContext Result.NotDue
            }
            val requestedAt = clock()
            val mutex = sourceMutexes.getOrPut(source.id) { Mutex() }
            mutex.withLock {
                // Otro refresco de esta misma fuente se COMPLETÓ (fetchedAt) mientras esperábamos
                // el mutex, después de nuestra petición: repetir la descarga sería trabajo inútil.
                // Acotado a una ventana (ver EpgIngestConfig.alreadyFreshWindowMs) para que un
                // reloj puesto hacia atrás no bloquee los refrescos.
                val committedMeta = diskCache.committedMetadata(source)
                val completedBefore = committedMeta?.fetchedAt
                if (completedBefore != null &&
                    completedBefore >= requestedAt &&
                    completedBefore - requestedAt < config.alreadyFreshWindowMs
                ) {
                    return@withLock Result.AlreadyFresh
                }
                // Sello del intento, MONÓTONO: nunca menor que el último promovido aunque el reloj
                // del dispositivo haya retrocedido. Así la protección contra descargas obsoletas
                // (sello menor que el último promovido -> descartar) es exacta y un reloj atrasado
                // no puede dejar la fuente sin refrescar.
                val ingestToken = maxOf(requestedAt, (committedMeta?.committedFetchStartedAt ?: 0L) + 1L)
                runIngest(source, userAgent, ingestToken = ingestToken, nowMs = clock())
            }
        }

    /**
     * Limpieza de huérfanos de un proceso anterior que murió a mitad de ingesta: filas de staging
     * (de cualquier fuente e intento) y temporales `.part`. Llamar al arrancar la app, antes de
     * cualquier ingesta; también es seguro en cualquier otro momento en que no haya ingestas.
     */
    suspend fun cleanOrphans() {
        withContext(Dispatchers.IO) {
            runCatching { stagingDao.deleteAll() }
                .onFailure { TramaLog.w(TAG, "No se pudo limpiar el staging EPG huérfano", it) }
            runCatching { diskCache.cleanOrphanParts() }
                .onFailure { TramaLog.w(TAG, "No se pudieron limpiar los temporales EPG huérfanos", it) }
        }
    }

    /**
     * [ingestToken]: sello del intento (ver [refresh]); también aísla sus filas de staging.
     * [nowMs]: instante real para el corte de retención (no el sello, que puede ir por delante
     * del reloj si este retrocedió).
     */
    private suspend fun runIngest(source: EpgSourceEntity, userAgent: String?, ingestToken: Long, nowMs: Long): Result {
        val overallStart = EpgMetrics.now()
        val options = XmlTvParseOptions.forSource(source, nowMillis = nowMs)
        val previousProgrammes = epgProgrammeDao.countBySource(source.id)
        val conditional = conditionalHeadersFor(source, previousProgrammes)

        // 1) Descarga a un temporal único por intento.
        val partFile = diskCache.newPartFile(source.id)
        // DIAG temporal (investigación arranque en frío): aislar cuánto de la ingesta es
        // descarga de red (fetcher.fetch, HttpURLConnection propio, sin relación con el
        // OkHttp/Media3 del reproductor) frente a trabajo local (staging/Room/CPU).
        val downloadStart = EpgMetrics.now()
        val download = try {
            fetcher.fetch(source.url, userAgent, partFile, conditional)
        } catch (e: CancellationException) {
            partFile.delete()
            throw e
        } catch (e: Exception) {
            partFile.delete()
            TramaLog.w(TAG, "No se pudo descargar EPG ${source.name}", e)
            return Result.Failed(e.message ?: "Descarga fallida", retryable = isRetryable(e))
        }

        if (download is EpgLoader.DownloadOutcome.NotModified) {
            partFile.delete()
            diskCache.touchFetchedAt(source, nowMs = clock())
            diskCache.clearRejectionState(source.id)
            options.minEndTimeMillis?.let { cutoff ->
                runCatching { epgProgrammeDao.deleteExpired(source.id, cutoff) }
                    .onFailure { TramaLog.w(TAG, "No se pudo purgar EPG ${source.name} tras 304", it) }
            }
            EpgMetrics.log("ingest", EpgMetrics.elapsedMs(overallStart), "source" to source.id, "phase" to "notModified")
            return Result.NotModified
        }
        val validators = (download as EpgLoader.DownloadOutcome.Downloaded).validators
        // DIAG temporal: tiempo real de red (incluye la query previousProgrammes previa, que es
        // una lectura Room ligera, no debería pesar frente a la descarga).
        val downloadMs = EpgMetrics.elapsedMs(downloadStart)

        // 2) Staging por lotes desde el fichero. Canales (pequeños) en memoria para el swap.
        val channels = ArrayList<XmlTvChannel>()
        val stageStart = EpgMetrics.now()
        try {
            stageProgrammes(source.id, ingestToken, partFile, options, channels)
        } catch (e: CancellationException) {
            discardIngest(source.id, ingestToken, partFile)
            throw e
        } catch (e: Exception) {
            discardIngest(source.id, ingestToken, partFile)
            TramaLog.w(TAG, "EPG ${source.name} no ingerida (parseo)", e)
            return when {
                e is EpgLoadException || e is ZipException ->
                    Result.Rejected(e.message ?: EpgLoadException.INVALID_XML_MESSAGE)
                else -> Result.Failed(e.message ?: "Fallo de E/S", retryable = isRetryable(e))
            }
        }
        EpgMetrics.log("ingest", EpgMetrics.elapsedMs(stageStart), "source" to source.id, "phase" to "staged")

        // 3) Validación sobre lo que de verdad hay en staging.
        // DIAG temporal: summarizeIngest es una agregación Room (COUNT/MIN/MAX) sobre la
        // tabla de staging — si tarda, apunta a contención de Room, no de red.
        val summarizeStart = EpgMetrics.now()
        val summary = stagingDao.summarizeIngest(source.id, ingestToken)
        val summarizeMs = EpgMetrics.elapsedMs(summarizeStart)
        val stats = EpgIngestStats(
            channels = channels.size,
            programmes = summary.programmes,
            channelsWithProgrammes = summary.channelsWithProgrammes,
            earliestStartMs = summary.earliestStartMs,
            latestEndMs = summary.latestEndMs,
            previousProgrammes = previousProgrammes
        )
        val verdict = EpgIngestValidator.validate(stats, config)
        if (verdict is EpgIngestValidator.Verdict.Reject) {
            val discardStart = EpgMetrics.now()
            discardIngest(source.id, ingestToken, partFile)
            diskCache.recordRejection(source.id, nowMs = clock())
            val discardMs = EpgMetrics.elapsedMs(discardStart)
            TramaLog.w(TAG, "EPG ${source.name} rechazada: ${verdict.reason}")
            EpgMetrics.log(
                "ingest", EpgMetrics.elapsedMs(overallStart),
                "source" to source.id, "phase" to "rejected", "reason" to verdict.reason,
                // DIAG temporal: desglose para localizar el cuello de botella real.
                "downloadMs" to downloadMs, "summarizeMs" to summarizeMs, "discardMs" to discardMs
            )
            return Result.Rejected(verdict.reason)
        }
        val warnings = (verdict as EpgIngestValidator.Verdict.Accept).warnings
        warnings.forEach { TramaLog.w(TAG, "EPG ${source.name}: $it") }

        // 4) Protección contra descargas obsoletas: si otro intento más reciente ya promovió
        //    (otra instancia, o un llamador fuera del mutex), este no puede pisarlo.
        val committed = diskCache.lastCommittedFetchStartedAt(source)
        if (committed != null && committed > ingestToken) {
            discardIngest(source.id, ingestToken, partFile)
            EpgMetrics.log("ingest", EpgMetrics.elapsedMs(overallStart), "source" to source.id, "phase" to "discardedStale")
            return Result.Discarded("Ya se promovió una descarga más reciente")
        }

        beforeSwapHook?.invoke(source.id, ingestToken)

        // 5) Swap atómico: una única transacción.
        val channelEntities = channels.map { channel ->
            EpgChannelEntity(
                sourceId = source.id,
                channelId = channel.id,
                displayName = channel.displayNames.firstOrNull()?.trim().orEmpty().ifBlank { channel.id },
                iconUrl = channel.iconUrls.firstOrNull()
            )
        }
        val aliasEntities = EpgChannelMatcher.buildAliasToChannelId(channels).map { (alias, channelId) ->
            EpgAliasEntity(sourceId = source.id, channelId = channelId, aliasNormalized = alias)
        }
        val swapStart = EpgMetrics.now()
        var replacedActive = 0
        var txnAcquireMs = -1L
        try {
            database.withTransaction {
                // DIAG temporal: tiempo desde "pedimos entrar" hasta "estamos dentro" de la
                // transacción Room. Room serializa TODAS las transacciones de la BD (aunque
                // toquen tablas distintas) por un único executor — si otra transacción (p. ej.
                // la ingesta de otra fuente EPG) está en curso, esto mide la cola de espera.
                if (txnAcquireMs < 0) txnAcquireMs = EpgMetrics.elapsedMs(swapStart)
                // Canales y alias: reemplazo total (sin historial que conservar aquí).
                epgChannelDao.deleteBySource(source.id)
                epgAliasDao.deleteBySource(source.id)
                channelEntities.chunked(config.batchSize).forEach { epgChannelDao.insertAll(it) }
                aliasEntities.chunked(config.batchSize).forEach { epgAliasDao.insertAll(it) }
                // Programas: sustitución por cobertura por canal + promoción desde staging.
                replacedActive = stagingDao.deleteActiveCoveredByIngest(source.id, ingestToken)
                stagingDao.promoteToActive(source.id, ingestToken)
                stagingDao.deleteIngest(source.id, ingestToken)
                // Purga de retención, separada de la cobertura: solo lo que superó el corte.
                options.minEndTimeMillis?.let { cutoff -> epgProgrammeDao.deleteExpired(source.id, cutoff) }
            }
        } catch (e: CancellationException) {
            discardIngest(source.id, ingestToken, partFile)
            throw e
        } catch (e: Exception) {
            discardIngest(source.id, ingestToken, partFile)
            TramaLog.w(TAG, "Fallo promoviendo EPG ${source.name}; datos activos intactos", e)
            return Result.Failed(e.message ?: "Fallo al escribir en Room", retryable = true)
        }

        // 6) Disco: el temporal pasa a ser el payload y se sellan los metadatos.
        diskCache.commitPayload(source, partFile, validators, fetchStartedAt = ingestToken, committedAt = clock())
        diskCache.clearRejectionState(source.id)
        EpgMetrics.log(
            "ingest", EpgMetrics.elapsedMs(overallStart),
            "source" to source.id, "phase" to "promoted",
            "channels" to stats.channels, "programmes" to stats.programmes,
            "replacedActive" to replacedActive, "swapMs" to EpgMetrics.elapsedMs(swapStart),
            // DIAG temporal: mismo desglose que en "rejected" + espera de la transacción Room.
            "downloadMs" to downloadMs, "summarizeMs" to summarizeMs, "txnAcquireMs" to txnAcquireMs
        )
        return Result.Promoted(
            programmes = stats.programmes,
            channels = stats.channels,
            replacedActive = replacedActive,
            warnings = warnings
        )
    }

    /**
     * Petición condicional solo cuando un 304 sería correcto: hay programas de la fuente en Room
     * (si la BD se vació, un 304 dejaría la guía vacía para siempre) y el desfase con el que se
     * ingirió es el actual (el `timeShift` se aplica al parsear; si cambió hay que reingerir).
     */
    private fun conditionalHeadersFor(source: EpgSourceEntity, activeProgrammes: Int): EpgLoader.ConditionalHeaders? {
        if (activeProgrammes <= 0) return null
        val meta = diskCache.committedMetadata(source) ?: return null
        if (meta.timeShiftMinutes != source.timeShift) return null
        val headers = EpgLoader.ConditionalHeaders(etag = meta.etag, lastModified = meta.lastModified)
        return headers.takeUnless { it.isEmpty }
    }

    private suspend fun stageProgrammes(
        sourceId: Long,
        ingestToken: Long,
        partFile: File,
        options: XmlTvParseOptions,
        channelsOut: MutableList<XmlTvChannel>
    ) {
        val batch = ArrayList<EpgProgrammeStagingEntity>(config.batchSize)
        fetcher.open(partFile).use { stream ->
            for (event in XmlTvParser.stream(stream, options = options)) {
                when (event) {
                    is XmlTvEvent.Channel -> channelsOut += event.channel
                    is XmlTvEvent.Programme -> {
                        toStagingEntity(sourceId, ingestToken, event.programme, options.timeShiftMinutes)
                            ?.let { batch += it }
                        if (batch.size >= config.batchSize) {
                            stagingDao.insertAll(batch)
                            batch.clear()
                            yield()
                        }
                    }
                }
            }
        }
        if (batch.isNotEmpty()) stagingDao.insertAll(batch)
    }

    /** Misma conversión que hacía `EpgRoomMirror`: desfase, descarte de `end <= start`, título por defecto. */
    private fun toStagingEntity(
        sourceId: Long,
        ingestToken: Long,
        programme: XmlTvProgramme,
        timeShiftMinutes: Int
    ): EpgProgrammeStagingEntity? {
        val startMs = XmlTvDateTimeParser.parseToEpochMillis(programme.start, timeShiftMinutes) ?: return null
        val endMs = XmlTvDateTimeParser.parseToEpochMillis(programme.stop, timeShiftMinutes) ?: return null
        if (endMs <= startMs) return null
        val title = programme.title?.trim().orEmpty().ifBlank { "Sin título" }
        return EpgProgrammeStagingEntity(
            sourceId = sourceId,
            ingestToken = ingestToken,
            channelId = programme.channelId,
            startTime = startMs,
            endTime = endMs,
            title = title,
            description = programme.description?.trim()?.takeIf { it.isNotEmpty() },
            category = programme.categories.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
            titleNormalized = CatalogTitleNormalizer.normalize(title)
        )
    }

    private suspend fun discardIngest(sourceId: Long, ingestToken: Long, partFile: File) {
        runCatching { stagingDao.deleteIngest(sourceId, ingestToken) }
            .onFailure { TramaLog.w(TAG, "No se pudo vaciar el staging EPG de la fuente $sourceId", it) }
        partFile.delete()
    }

    private fun isRetryable(e: Throwable): Boolean {
        var current: Throwable? = e
        while (current != null) {
            if (current is IOException) return true
            current = current.cause
        }
        return false
    }

    companion object {
        private const val TAG = "EpgIngestPipeline"
    }
}

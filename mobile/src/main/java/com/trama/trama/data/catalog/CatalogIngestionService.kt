package com.trama.trama.data.catalog

import androidx.room.withTransaction
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.dao.EpisodeDao
import com.trama.trama.data.local.dao.MovieDao
import com.trama.trama.data.local.dao.SeriesDao
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.mapper.toChannelEntity
import com.trama.trama.data.local.mapper.toEpisodeEntities
import com.trama.trama.data.local.mapper.toMovieEntity
import com.trama.trama.data.local.mapper.toSeriesEntity
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.AnalyzedSeries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Id de escritura temporal para reanalizar/refrescar una playlist ya existente sin tocar su
 * catálogo actual hasta que la importación termina con éxito
 * (reemplazo sin ventana vacía). Los ids reales son siempre positivos (autoGenerate de Room), así
 * que el negativo del id real no puede colisionar con ninguna playlist real.
 */
object CatalogIngestionIds {
    fun stagingIdFor(playlistId: Long): Long = -playlistId
}

/**
 * Diagnóstico temporal: dos fichas de Cine con streamId repetido reproducen siempre la misma
 * (`CatalogItem.id` = streamId, y la resolución por id solo puede devolver una fila). Se llama
 * tras cada import/promoción; si detecta filas repetidas las vuelca a logcat con tag
 * "CatalogDupStreamId" para localizar el origen exacto sin necesidad de abrir la BD a mano.
 */
private suspend fun logDuplicateMovieStreamIds(playlistId: Long, movieDao: MovieDao) {
    if (playlistId <= 0L) return
    val duplicates = runCatching { movieDao.findDuplicateStreamIds(playlistId) }.getOrNull()
    if (duplicates.isNullOrEmpty()) return
    duplicates.groupBy { it.streamId }.forEach { (streamId, rows) ->
        TramaLog.w(
            "CatalogDupStreamId",
            "playlistId=$playlistId streamId=$streamId compartido por ${rows.size} filas: " +
                rows.joinToString { "rowId=${it.rowId} name=\"${it.name}\" categoryId=${it.categoryId}" }
        )
    }
}

/**
 * Inserta el catálogo (canales/películas/series/episodios) en Room de forma incremental, por
 * lotes acotados, a medida que se analiza — nunca acumula el catálogo completo en memoria antes
 * de persistir.
 */
class CatalogIngestionService(
    private val database: TramaDatabase,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao
) {

    /**
     * [writeTargetPlaylistId] es el id contra el que se escribe de verdad durante el análisis:
     * el id real para una playlist nueva (no hay nada que proteger todavía), o un id de staging
     * ([CatalogIngestionIds.stagingIdFor]) para una playlist ya existente que se está
     * reanalizando o refrescando — así su catálogo anterior permanece intacto y visible hasta que
     * [promote] lo sustituye de forma atómica al terminar con éxito.
     */
    suspend fun createSink(writeTargetPlaylistId: Long): CatalogIngestionSink {
        logDatabaseModeOnce()
        clearPlaylistCatalog(writeTargetPlaylistId)
        CatalogDebugLog.catalog("STAGING sink created writeTargetPlaylistId=$writeTargetPlaylistId")
        return CatalogIngestionSink(writeTargetPlaylistId, database, channelDao, movieDao, seriesDao, episodeDao)
    }

    /**
     * DIAGNÓSTICO (solo lectura): registra una vez por proceso el `journal_mode` real con el que
     * SQLite abrió la base — Room lo decide solo (AUTOMATIC) y el valor no se puede deducir del
     * código. Sirve para confirmar o descartar la contención lectura/escritura. NO cambia nada.
     */
    private fun logDatabaseModeOnce() {
        if (journalModeLogged) return
        journalModeLogged = true
        runCatching {
            database.openHelper.readableDatabase.query("PRAGMA journal_mode").use { cursor ->
                val mode = if (cursor.moveToFirst()) cursor.getString(0) else "?"
                CatalogDebugLog.catalog("DB journal_mode=$mode")
            }
        }.onFailure { CatalogDebugLog.catalog("DB journal_mode=unavailable (${it.javaClass.simpleName})") }
    }

    @Volatile private var journalModeLogged = false

    suspend fun clearPlaylistCatalog(playlistId: Long) = database.withTransaction {
        channelDao.deleteByPlaylist(playlistId)
        movieDao.deleteByPlaylist(playlistId)
        seriesDao.deleteByPlaylist(playlistId)
        episodeDao.deleteByPlaylist(playlistId)
    }

    /**
     * Sustituye el catálogo de [realPlaylistId] por el que se acaba de escribir bajo
     * [stagingPlaylistId]: borra lo anterior y reasigna los ids de staging al id real dentro de
     * la misma transacción, sin releer, remapear ni reinsertar una sola fila — es la única
     * operación que toca el catálogo real de una playlist existente durante todo el proceso, así
     * que para un lector concurrente el cambio sigue siendo un único salto atómico, igual que
     * antes, aunque la escritura del nuevo contenido haya sido incremental.
     */
    suspend fun promote(stagingPlaylistId: Long, realPlaylistId: Long) {
        if (stagingPlaylistId == realPlaylistId) return
        val promoteStartedAt = CatalogDebugLog.now()
        CatalogDebugLog.catalog("PROMOTION start staging=$stagingPlaylistId real=$realPlaylistId")
        database.withTransaction {
            channelDao.deleteByPlaylist(realPlaylistId)
            movieDao.deleteByPlaylist(realPlaylistId)
            seriesDao.deleteByPlaylist(realPlaylistId)
            episodeDao.deleteByPlaylist(realPlaylistId)
            channelDao.reassignPlaylist(stagingPlaylistId, realPlaylistId)
            movieDao.reassignPlaylist(stagingPlaylistId, realPlaylistId)
            seriesDao.reassignPlaylist(stagingPlaylistId, realPlaylistId)
            episodeDao.reassignPlaylist(stagingPlaylistId, realPlaylistId)
        }
        // Resincroniza fuera de la transacción de reasignación: reconstruir aquí, una sola vez,
        // ya deja limpios también los huecos huérfanos que dejaba el DELETE del catálogo anterior
        // (las tablas *_fts son FTS4 externas y no se resincronizan solas con DELETE/UPDATE). Es
        // el único rebuild de este refresco — CatalogIngestionSink.finish() se llama con
        // rebuildFts=false cuando sabe que va a promoverse, precisamente para no duplicar este
        // mismo trabajo.
        CatalogDebugLog.catalog(
            "PROMOTION transaction committed durationMs=${CatalogDebugLog.elapsedMs(promoteStartedAt)}"
        )
        val ftsStartedAt = CatalogImportMetrics.now()
        channelDao.rebuildFtsIndex()
        movieDao.rebuildFtsIndex()
        seriesDao.rebuildFtsIndex()
        CatalogImportMetrics.log(
            "catalog.promoteRebuildFts", CatalogImportMetrics.elapsedMs(ftsStartedAt),
            "stagingPlaylistId" to stagingPlaylistId, "realPlaylistId" to realPlaylistId
        )
        CatalogDebugLog.catalog(
            "PROMOTION FTS rebuild done durationMs=${CatalogImportMetrics.elapsedMs(ftsStartedAt)} " +
                "totalMs=${CatalogDebugLog.elapsedMs(promoteStartedAt)}"
        )
        logDuplicateMovieStreamIds(realPlaylistId, movieDao)
    }

    /**
     * Limpieza completa del catálogo de una playlist ya eliminada: borra sus filas y resincroniza
     * los índices FTS en el mismo paso — a diferencia de [clearPlaylistCatalog] (usada también
     * para descartar staging sin FTS que resincronizar todavía), aquí sí puede haber entradas FTS
     * apuntando a las filas borradas, así que hace falta reconstruir para no dejarlas huérfanas
     * (antes el borrado nunca
     * resincronizaba FTS). Pensada para ejecutarse en segundo plano tras un borrado ya confirmado
     * para el usuario, nunca en el camino síncrono de borrar una playlist.
     */
    suspend fun deleteCatalogAndRebuildIndex(playlistId: Long) {
        clearPlaylistCatalog(playlistId)
        channelDao.rebuildFtsIndex()
        movieDao.rebuildFtsIndex()
        seriesDao.rebuildFtsIndex()
    }

    /**
     * Limpieza síncrona de varios playlistIds a la vez, con un único rebuild de FTS al final (en
     * vez de uno por id) — pensada para restaurar un backup: ahí la sustitución de `playlists` es
     * "todo o nada" y ya se está mostrando un diálogo de espera propio, así que a diferencia de
     * [deleteCatalogAndRebuildIndex] (que sí difiere a un worker en segundo plano para no bloquear
     * al usuario tras un borrado) aquí SÍ conviene esperar: garantiza que la caché de catálogo
     * queda vacía antes de que la app se reinicie y compruebe qué playlists necesitan
     * resincronizarse ([com.trama.trama.data.repository.PlaylistRepository.isPlaylistCacheInaccessible]) — si esa
     * limpieza quedara pendiente en segundo plano, esa comprobación podría correr antes y ver
     * datos obsoletos como si fueran válidos.
     */
    suspend fun clearPlaylistsCatalog(playlistIds: Collection<Long>) {
        if (playlistIds.isEmpty()) return
        val purgeStartedAt = CatalogDebugLog.now()
        var channels = 0
        var movies = 0
        var series = 0
        database.withTransaction {
            for (playlistId in playlistIds) {
                channels += channelDao.countByPlaylist(playlistId)
                movies += movieDao.countByPlaylist(playlistId)
                series += seriesDao.countByPlaylist(playlistId)
                channelDao.deleteByPlaylist(playlistId)
                movieDao.deleteByPlaylist(playlistId)
                seriesDao.deleteByPlaylist(playlistId)
                episodeDao.deleteByPlaylist(playlistId)
            }
        }
        CatalogDebugLog.restore(
            "PURGE catalog done playlistIds=$playlistIds rowsBefore(channels=$channels movies=$movies " +
                "series=$series) durationMs=${CatalogDebugLog.elapsedMs(purgeStartedAt)}"
        )
        val ftsStartedAt = CatalogDebugLog.now()
        channelDao.rebuildFtsIndex()
        movieDao.rebuildFtsIndex()
        seriesDao.rebuildFtsIndex()
        CatalogDebugLog.restore("FTS rebuild done durationMs=${CatalogDebugLog.elapsedMs(ftsStartedAt)}")
    }

    suspend fun hasCatalogData(playlistId: Long): Boolean =
        channelDao.countByPlaylist(playlistId) > 0 ||
            movieDao.countByPlaylist(playlistId) > 0 ||
            seriesDao.countByPlaylist(playlistId) > 0

    companion object {
        const val BATCH_SIZE = 500
    }
}

private sealed class QueueEntry {
    class Channel(val item: AnalyzedItem) : QueueEntry()
    class Movie(val item: AnalyzedItem) : QueueEntry()
    class Series(val item: AnalyzedSeries) : QueueEntry()
    /** Vuelca los búferes a Room sin terminar el escritor (ver [CatalogIngestionSink.flushPending]). */
    class Flush(val done: CompletableDeferred<Unit>) : QueueEntry()
    object EndOfStream : QueueEntry()
}

/**
 * Recibe canales/películas/series a medida que se analizan y los persiste en Room en lotes de
 * [CatalogIngestionService.BATCH_SIZE], en un hilo de escritura dedicado, independiente del hilo
 * que lee la red.
 *
 * Antes, cada lote se volcaba con `runBlocking` en el propio hilo que estaba leyendo el
 * `InputStream` de la respuesta HTTP de Xtream (el `JsonReader` invoca `append*` directamente
 * mientras consume el socket): mientras duraba el `INSERT` en Room, nadie volvía a llamar a
 * `read()` sobre el socket. En dispositivos rápidos ese `INSERT` es tan corto que la pausa pasa
 * desapercibida; en dispositivos modestos (CPU/flash lentos, `journalMode` TRUNCATE en vez de WAL
 * por `isLowRamDevice()`, escritura de Room compitiendo con otras escrituras a la misma
 * `TramaDatabase`) esa misma pausa puede alargarse hasta superar el idle-timeout del servidor
 * Xtream, que entonces cierra la conexión a mitad de importación.
 *
 * Ahora `append*` solo encola el elemento en una cola acotada ([QUEUE_CAPACITY]) que un único
 * hilo de escritura ([writerScope]) consume de forma continua e independiente, formando el lote y
 * volcándolo a Room por su cuenta. `append*` solo bloquea al hilo lector si la cola está llena
 * (el escritor va varios lotes por detrás) — nunca por la duración de un `INSERT` en curso, que
 * ahora corre en paralelo mientras la red sigue leyéndose. La cola tiene tamaño fijo: la memoria
 * retenida sigue acotada igual que antes, no crece con el tamaño del catálogo.
 */
class CatalogIngestionSink(
    private val playlistId: Long,
    private val database: TramaDatabase,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao
) {
    private val queue = ArrayBlockingQueue<QueueEntry>(QUEUE_CAPACITY)
    private val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Volatile private var writerFailure: Throwable? = null
    @Volatile private var wroteAnything = false

    // Deduplicación (Fase 4B): solo el hilo de escritura ([writerScope], limitedParallelism(1))
    // toca estos dos sets, así que no hace falta sincronización — persisten a lo largo de TODA la
    // importación (no se reinician por lote), para que "primera aparición" sea correcto aunque el
    // duplicado caiga en un lote posterior. `seenMovieIdentities` usa el mismo valor que ya se
    // graba como `MovieEntity.streamId` (streamId real de Xtream, o url en M3U — ver
    // CatalogIdentity.movieId): es la única señal de "URL" que existe de verdad en Xtream (su URL
    // de reproducción se CALCULA a partir del streamId, nunca llega como campo propio), así que
    // deduplicar por streamId ahí equivale exactamente a deduplicar por URL, sin inventar nada.
    // `seenEpisodeUrls` deduplica episodios (nivel de contenido real con URL propia) — nunca
    // series: una serie con episodios duplicados sigue siendo UNA fila en `series`.
    private val seenMovieIdentities = HashSet<String>()
    private val seenEpisodeUrls = HashSet<String>()

    // Instrumentación (sesión de diagnóstico con datos
    // reales): cuánto tiempo pasa el hilo de red bloqueado porque la cola de escritura está
    // llena — es la medida directa de si Room está retrasando el consumo de la respuesta HTTP.
    @Volatile private var enqueueCount: Long = 0L
    @Volatile private var enqueueBlockedCount: Int = 0
    @Volatile private var enqueueBlockedMs: Long = 0L

    private val writerJob: Job = writerScope.launch { runWriter() }

    val isEmpty: Boolean
        get() = !wroteAnything && queue.isEmpty()

    fun appendChannel(item: AnalyzedItem) = enqueue(QueueEntry.Channel(item))
    fun appendMovie(item: AnalyzedItem) = enqueue(QueueEntry.Movie(item))
    fun appendSeries(item: AnalyzedSeries) = enqueue(QueueEntry.Series(item))

    /**
     * Bloquea al hilo llamador (el que está leyendo la red) solo si la cola está llena — esa es
     * la única contrapresión real que queda: nunca bloquea por un `INSERT` en curso, porque ese
     * `INSERT` corre en [writerScope], no aquí. Sondea con timeout en vez de un `put()`
     * indefinido para poder detectar un escritor que ya murió (excepción) y que por tanto nunca
     * va a volver a vaciar la cola — sin este sondeo, un fallo de Room dejaría al hilo de red
     * bloqueado para siempre en el siguiente elemento.
     */
    private fun enqueue(entry: QueueEntry) {
        enqueueCount++
        val firstAttemptAt = CatalogImportMetrics.now()
        var attempts = 0
        while (true) {
            writerFailure?.let { throw CatalogIngestionWriteException(it) }
            attempts++
            if (queue.offer(entry, ENQUEUE_POLL_MS, TimeUnit.MILLISECONDS)) {
                if (attempts > 1) {
                    enqueueBlockedCount++
                    enqueueBlockedMs += CatalogImportMetrics.elapsedMs(firstAttemptAt)
                }
                return
            }
        }
    }

    /**
     * Aborta el escritor en segundo plano sin esperar a que drene la cola — para cuando el propio
     * análisis (lectura de red o parseo) falla y por tanto nunca va a llamar a [finish]. Deja el
     * catálogo tal cual esté a medio escribir; quien creó este sink es responsable de descartarlo
     * (`clearPlaylistCatalog`/`discardStagedIngestion`). Sin esto, el hilo de escritura se
     * quedaría esperando para siempre en la cola vacía.
     */
    fun cancel() {
        writerScope.cancel()
    }

    /**
     * Vuelca lo que quede pendiente y espera a que el escritor termine. [rebuildFts] controla si
     * se resincroniza el índice FTS aquí mismo — pásalo a `false` cuando quien llama sabe que va
     * a promover este sink de un id de staging al id real justo después
     * ([CatalogIngestionService.promote]), que ya hace su propio rebuild completo tras la
     * reasignación: sin este flag se reconstruía el índice FTS completo dos veces seguidas en
     * cada refresco de una playlist existente (una vez aquí, indexando filas de staging que se
     * iban a descartar en el siguiente paso, y otra vez en `promote`) — con catálogos grandes,
     * cada rebuild recorre la tabla de contenido entera, así que la segunda pasada era tiempo
     * puro tirado a la basura, medido en varios segundos por refresco.
     */
    /**
     * Deja en Room todo lo encolado hasta ahora (los búferes solo se vuelcan al llegar a
     * [CatalogIngestionService.BATCH_SIZE] o al terminar) y sigue aceptando elementos. Para
     * publicar una fase ya descargada de una PRIMERA importación mientras continúan las demás.
     */
    suspend fun flushPending() {
        val done = CompletableDeferred<Unit>()
        enqueue(QueueEntry.Flush(done))
        // Si el escritor muere no completará la señal: se espera a lo primero que ocurra.
        select<Unit> {
            done.onAwait { }
            writerJob.onJoin { }
        }
        writerFailure?.let { throw CatalogIngestionWriteException(it) }
    }

    suspend fun finish(rebuildFts: Boolean = true) {
        enqueue(QueueEntry.EndOfStream)
        writerJob.join()
        writerFailure?.let { throw CatalogIngestionWriteException(it) }
        if (wroteAnything && rebuildFts) {
            val ftsStartedAt = CatalogImportMetrics.now()
            channelDao.rebuildFtsIndex()
            movieDao.rebuildFtsIndex()
            seriesDao.rebuildFtsIndex()
            CatalogImportMetrics.log(
                "catalog.rebuildFts", CatalogImportMetrics.elapsedMs(ftsStartedAt), "playlistId" to playlistId
            )
            CatalogDebugLog.catalog(
                "sink finish FTS rebuild playlistId=$playlistId durationMs=${CatalogImportMetrics.elapsedMs(ftsStartedAt)}"
            )
        }
        CatalogDebugLog.catalog(
            "sink finished playlistId=$playlistId enqueued=$enqueueCount blockedCount=$enqueueBlockedCount " +
                "blockedMs=$enqueueBlockedMs rebuildFts=$rebuildFts"
        )
        CatalogImportMetrics.log(
            "catalog.sinkSummary", null,
            "playlistId" to playlistId,
            "enqueueCount" to enqueueCount,
            "enqueueBlockedCount" to enqueueBlockedCount,
            "enqueueBlockedMs" to enqueueBlockedMs
        )
        if (wroteAnything) logDuplicateMovieStreamIds(playlistId, movieDao)
    }

    private suspend fun runWriter() {
        val channelBuffer = ArrayList<AnalyzedItem>(CatalogIngestionService.BATCH_SIZE)
        val movieBuffer = ArrayList<AnalyzedItem>(CatalogIngestionService.BATCH_SIZE)
        val seriesBuffer = ArrayList<AnalyzedSeries>(CatalogIngestionService.BATCH_SIZE)
        try {
            // take() bloqueante evitado a propósito: poll() con timeout deja revisar
            // periódicamente si writerScope se ha cancelado ([cancel]) sin pagar, en el hilo
            // dedicado de escritura, el coste de registrar un manejador de cancelación por cada
            // elemento (lo que hacía runInterruptible antes, aquí, en el camino caliente).
            while (currentCoroutineContext().isActive) {
                val entry = queue.poll(WRITER_POLL_MS, TimeUnit.MILLISECONDS) ?: continue
                when (entry) {
                    is QueueEntry.Channel -> {
                        channelBuffer += entry.item
                        if (channelBuffer.size >= CatalogIngestionService.BATCH_SIZE) flushChannels(channelBuffer)
                    }
                    is QueueEntry.Movie -> {
                        movieBuffer += entry.item
                        if (movieBuffer.size >= CatalogIngestionService.BATCH_SIZE) flushMovies(movieBuffer)
                    }
                    is QueueEntry.Series -> {
                        seriesBuffer += entry.item
                        if (seriesBuffer.size >= CatalogIngestionService.BATCH_SIZE) flushSeries(seriesBuffer)
                    }
                    is QueueEntry.Flush -> {
                        val flushStartedAt = CatalogDebugLog.now()
                        flushChannels(channelBuffer)
                        flushMovies(movieBuffer)
                        flushSeries(seriesBuffer)
                        CatalogDebugLog.catalog(
                            "sink flushPending playlistId=$playlistId durationMs=${CatalogDebugLog.elapsedMs(flushStartedAt)}"
                        )
                        entry.done.complete(Unit)
                    }
                    QueueEntry.EndOfStream -> {
                        flushChannels(channelBuffer)
                        flushMovies(movieBuffer)
                        flushSeries(seriesBuffer)
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            writerFailure = e
            TramaLog.e(TAG, "Fallo al persistir el catálogo de la playlist $playlistId", e)
        }
    }

    private suspend fun flushChannels(buffer: MutableList<AnalyzedItem>) {
        if (buffer.isEmpty()) return
        val count = buffer.size
        val mapStartedAt = CatalogImportMetrics.now()
        val entities = buffer.map { it.toChannelEntity(playlistId) }
        val mapMs = CatalogImportMetrics.elapsedMs(mapStartedAt)
        val insertStartedAt = CatalogImportMetrics.now()
        channelDao.insertAll(entities)
        val insertMs = CatalogImportMetrics.elapsedMs(insertStartedAt)
        CatalogImportMetrics.log(
            "catalog.flushChannels", mapMs + insertMs,
            "playlistId" to playlistId, "count" to count,
            "mapMs" to mapMs, "insertMs" to insertMs, "queueSize" to queue.size
        )
        CatalogDebugLog.catalog(
            "batch channels playlistId=$playlistId count=$count insertMs=$insertMs queueSize=${queue.size}"
        )
        wroteAnything = true
        buffer.clear()
    }

    private suspend fun flushMovies(buffer: MutableList<AnalyzedItem>) {
        if (buffer.isEmpty()) return
        val count = buffer.size
        CatalogMapperMetrics.reset()
        val mapStartedAt = CatalogImportMetrics.now()
        // Sin streamId ni URL utilizable (CatalogIdentity.movieId) no hay identidad persistente
        // fiable para esa película: se descarta en vez de inventar un id técnico a partir de
        // name/listOrder — ver auditoría de identidad, Fase 4A.
        val mapped = buffer.mapNotNull { it.toMovieEntity(playlistId) }
        val discardedNoIdentity = count - mapped.size
        // Deduplicación por URL (Fase 4B): primera aparición conservada, siguientes con el mismo
        // streamId/url descartadas — ver comentario de seenMovieIdentities más arriba.
        val entities = mapped.filter { seenMovieIdentities.add(it.streamId) }
        val discardedDuplicate = mapped.size - entities.size
        val mapMs = CatalogImportMetrics.elapsedMs(mapStartedAt)
        val insertStartedAt = CatalogImportMetrics.now()
        movieDao.insertAll(entities)
        val insertMs = CatalogImportMetrics.elapsedMs(insertStartedAt)
        CatalogImportMetrics.log(
            "catalog.flushMovies", mapMs + insertMs,
            "playlistId" to playlistId, "count" to count,
            "discardedNoIdentity" to discardedNoIdentity, "discardedDuplicateUrl" to discardedDuplicate,
            "mapMs" to mapMs, "insertMs" to insertMs, "queueSize" to queue.size,
            "normalizeMs" to CatalogMapperMetrics.normalizeMs, "encodeExtrasMs" to CatalogMapperMetrics.encodeExtrasMs
        )
        CatalogDebugLog.catalog(
            "batch movies playlistId=$playlistId count=$count inserted=${entities.size} insertMs=$insertMs " +
                "queueSize=${queue.size}"
        )
        if (discardedNoIdentity > 0) {
            TramaLog.w(
                TAG,
                "flushMovies playlistId=$playlistId: $discardedNoIdentity de $count sin streamId/url utilizable, descartadas"
            )
        }
        if (discardedDuplicate > 0) {
            TramaLog.w(
                TAG,
                "flushMovies playlistId=$playlistId: $discardedDuplicate con streamId/url duplicado, descartadas (se conserva la primera aparición)"
            )
        }
        wroteAnything = true
        buffer.clear()
    }

    private suspend fun flushSeries(buffer: MutableList<AnalyzedSeries>) {
        if (buffer.isEmpty()) return
        val count = buffer.size
        CatalogMapperMetrics.reset()
        val mapStartedAt = CatalogImportMetrics.now()
        val seriesEntities = buffer.map { it.toSeriesEntity(playlistId) }
        // Cada AnalyzedSeries se convierte en UNA fila de `series` pase lo que pase con sus
        // episodios — la deduplicación de aquí abajo es de episodios (contenido con URL propia),
        // nunca de series (ver comentario de seenEpisodeUrls más arriba: no reduce seriesEntities).
        val allEpisodeEntities = buffer.zip(seriesEntities)
            .flatMap { (item, entity) -> item.toEpisodeEntities(playlistId, entity.seriesId) }
        val episodeEntities = allEpisodeEntities.filter { episode ->
            val url = episode.url?.trim()
            url.isNullOrBlank() || seenEpisodeUrls.add(url)
        }
        val discardedDuplicateEpisodes = allEpisodeEntities.size - episodeEntities.size
        val mapMs = CatalogImportMetrics.elapsedMs(mapStartedAt)
        val insertStartedAt = CatalogImportMetrics.now()
        database.withTransaction {
            seriesDao.insertAll(seriesEntities)
            if (episodeEntities.isNotEmpty()) episodeDao.insertAll(episodeEntities)
        }
        val insertMs = CatalogImportMetrics.elapsedMs(insertStartedAt)
        CatalogImportMetrics.log(
            "catalog.flushSeries", mapMs + insertMs,
            "playlistId" to playlistId, "seriesCount" to count, "episodeCount" to episodeEntities.size,
            "discardedDuplicateEpisodeUrl" to discardedDuplicateEpisodes,
            "mapMs" to mapMs, "insertMs" to insertMs, "queueSize" to queue.size,
            "normalizeMs" to CatalogMapperMetrics.normalizeMs, "encodeExtrasMs" to CatalogMapperMetrics.encodeExtrasMs
        )
        CatalogDebugLog.catalog(
            "batch series playlistId=$playlistId seriesCount=$count episodeCount=${episodeEntities.size} " +
                "insertMs=$insertMs queueSize=${queue.size}"
        )
        if (discardedDuplicateEpisodes > 0) {
            TramaLog.w(
                TAG,
                "flushSeries playlistId=$playlistId: $discardedDuplicateEpisodes episodios con URL duplicada, descartados (se conserva la primera aparición)"
            )
        }
        wroteAnything = true
        buffer.clear()
    }

    class CatalogIngestionWriteException(cause: Throwable) :
        Exception("No se pudo escribir el catálogo en Room", cause)

    companion object {
        private const val TAG = "CatalogIngestionSink"

        /** Nº de elementos en vuelo permitidos antes de que `append*` bloquee al hilo de red:
         * varios lotes ([CatalogIngestionService.BATCH_SIZE]) de margen para que lectura y
         * escritura se solapen sin que la cola crezca sin límite. */
        private const val QUEUE_CAPACITY = CatalogIngestionService.BATCH_SIZE * 4
        private const val ENQUEUE_POLL_MS = 200L
        private const val WRITER_POLL_MS = 200L
    }
}

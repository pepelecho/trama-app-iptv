package com.trama.trama.data.epg

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.data.epg.EpgRoomTestSupport.DAY
import com.trama.trama.data.epg.EpgRoomTestSupport.HOUR
import com.trama.trama.data.epg.EpgRoomTestSupport.NOW_MS
import com.trama.trama.data.epg.EpgRoomTestSupport.ProgrammeSpec
import com.trama.trama.data.epg.EpgRoomTestSupport.programme
import com.trama.trama.data.epg.EpgRoomTestSupport.source
import com.trama.trama.data.epg.EpgRoomTestSupport.staged
import com.trama.trama.data.epg.EpgRoomTestSupport.xmltv
import com.trama.trama.data.local.EpgDiskCacheStore
import com.trama.trama.data.local.dao.EpgProgrammeStagingDao
import com.trama.trama.data.local.entities.EpgProgrammeStagingEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPOutputStream

/**
 * Reestructuración de la guía, Etapa 1: garantías del pipeline de ingesta con Room en memoria
 * (Robolectric), un `EpgDiskCacheStore` real sobre el `filesDir` de pruebas y un fetcher falso
 * (sin red). Cada test nombra la garantía que demuestra.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EpgIngestPipelineTest {

    /** Sustituye a la red: escribe el XMLTV (o gzip) en el fichero de destino, o falla, o 304. */
    private class FakeFetcher : EpgPayloadFetcher {
        sealed class Response {
            data class Xml(val body: String, val gzip: Boolean = false, val etag: String? = null, val lastModified: String? = null) : Response()
            object NotModified : Response()
            data class Fail(val error: Exception) : Response()
        }

        var responder: suspend (EpgLoader.ConditionalHeaders?) -> Response = { Response.Xml("<tv></tv>") }
        @Volatile var fetches = 0
        val conditionals = mutableListOf<EpgLoader.ConditionalHeaders?>()
        private val loader = EpgLoader()

        override suspend fun fetch(
            source: String,
            userAgent: String?,
            target: File,
            conditional: EpgLoader.ConditionalHeaders?
        ): EpgLoader.DownloadOutcome {
            fetches++
            conditionals += conditional
            return when (val response = responder(conditional)) {
                is Response.Xml -> {
                    val bytes = response.body.toByteArray(Charsets.UTF_8)
                    target.writeBytes(if (response.gzip) gzip(bytes) else bytes)
                    EpgLoader.DownloadOutcome.Downloaded(EpgLoader.PayloadValidators(response.etag, response.lastModified))
                }
                Response.NotModified -> EpgLoader.DownloadOutcome.NotModified
                is Response.Fail -> throw response.error
            }
        }

        override fun open(file: File) = loader.openCachedStream(file)

        private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(bytes) }
        }.toByteArray()
    }

    /** Envuelve el DAO real para observar el tamaño de los lotes que escribe el pipeline. */
    private class BatchObservingStagingDao(private val delegate: EpgProgrammeStagingDao) : EpgProgrammeStagingDao by delegate {
        var maxBatch = 0
        var inserts = 0
        override suspend fun insertAll(programmes: List<EpgProgrammeStagingEntity>) {
            inserts++
            maxBatch = maxOf(maxBatch, programmes.size)
            delegate.insertAll(programmes)
        }
    }

    private lateinit var db: EpgTestDatabase
    private lateinit var diskCache: EpgDiskCacheStore
    private lateinit var fetcher: FakeFetcher
    private lateinit var pipeline: EpgIngestPipeline
    private var clockMs: Long = 0L
    private val cacheDir: File get() = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "epg_cache")

    private val src = source(id = 7L, retentionHours = 7 * 24)

    @Before
    fun setUp() {
        db = EpgRoomTestSupport.newInMemoryDatabase()
        cacheDir.deleteRecursively()
        diskCache = EpgDiskCacheStore(ApplicationProvider.getApplicationContext(), EpgLoader())
        fetcher = FakeFetcher()
        clockMs = System.currentTimeMillis()
        pipeline = newPipeline(fetcher) { clockMs }
    }

    @After
    fun tearDown() {
        db.close()
        cacheDir.deleteRecursively()
    }

    private fun newPipeline(
        fetcher: EpgPayloadFetcher,
        stagingDao: EpgProgrammeStagingDao = db.epgProgrammeStagingDao(),
        clock: () -> Long
    ) = EpgIngestPipeline(
        database = db,
        epgChannelDao = db.epgChannelDao(),
        epgAliasDao = db.epgAliasDao(),
        epgProgrammeDao = db.epgProgrammeDao(),
        stagingDao = stagingDao,
        fetcher = fetcher,
        diskCache = diskCache,
        config = EpgIngestConfig(batchSize = 100),
        clock = clock
    )

    private fun feed(vararg programmes: ProgrammeSpec, channels: List<String> = programmes.map { it.channelId }.distinct()) =
        xmltv(channels = channels, programmes = programmes.toList())

    private fun respondXml(body: String, etag: String? = null) {
        fetcher.responder = { FakeFetcher.Response.Xml(body, etag = etag) }
    }

    private suspend fun titles(channel: String, sourceId: Long = src.id) =
        db.epgProgrammeDao().getAllForChannel(sourceId, channel).map { it.title }

    private fun partFiles(): List<File> = cacheDir.listFiles { f -> f.name.endsWith(".part") }.orEmpty().toList()

    // ---------------------------------------------------------------------------------------
    // Camino normal
    // ---------------------------------------------------------------------------------------

    @Test
    fun `actualización normal promueve, deja el staging vacío y sella disco`() = runBlocking {
        respondXml(
            feed(
                ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1"),
                ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "a2"),
                ProgrammeSpec("b", NOW_MS, NOW_MS + HOUR, "b1")
            ),
            etag = "\"v1\""
        )

        val result = pipeline.refresh(src, userAgent = null, force = true)

        assertTrue(result.toString(), result is EpgIngestPipeline.Result.Promoted)
        result as EpgIngestPipeline.Result.Promoted
        assertEquals(3, result.programmes)
        assertEquals(2, result.channels)
        assertEquals(listOf("a1", "a2"), titles("a"))
        assertEquals(listOf("b1"), titles("b"))
        assertEquals(2, db.epgChannelDao().countBySource(src.id))
        assertTrue(db.epgAliasDao().countBySource(src.id) > 0)
        assertEquals(0, db.epgProgrammeStagingDao().countAll())
        assertTrue(diskCache.payloadFile(src.id).isFile)
        assertEquals(emptyList<File>(), partFiles())
        val meta = diskCache.committedMetadata(src)
        assertNotNull(meta)
        assertEquals("\"v1\"", meta!!.etag)
        assertEquals(src.timeShift, meta.timeShiftMinutes)
        assertEquals(clockMs, meta.committedFetchStartedAt)
        assertEquals(clockMs, diskCache.lastFetchedAt(src))
        assertNull(fetcher.conditionals.single())
    }

    @Test
    fun `un payload gzip se ingiere igual`() = runBlocking {
        fetcher.responder = { FakeFetcher.Response.Xml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "gz")), gzip = true) }

        val result = pipeline.refresh(src, null, force = true)

        assertTrue(result is EpgIngestPipeline.Result.Promoted)
        assertEquals(listOf("gz"), titles("a"))
    }

    @Test
    fun `cobertura por canal - fantasmas fuera, histórico y canal ausente intactos, feed reducido no destruye`() = runBlocking {
        val halfHour = 30 * 60_000L
        db.epgProgrammeDao().insertAll(
            listOf(
                programme(src.id, "a", NOW_MS - 5 * DAY, NOW_MS - 5 * DAY + HOUR, "histórico a"),
                programme(src.id, "a", NOW_MS, NOW_MS + HOUR, "fantasma a"),
                programme(src.id, "a", NOW_MS + 2 * HOUR, NOW_MS + 3 * HOUR, "reprogramado a"),
                programme(src.id, "a", NOW_MS + 3 * DAY, NOW_MS + 3 * DAY + HOUR, "futuro lejano a"),
                programme(src.id, "q", NOW_MS, NOW_MS + HOUR, "canal ausente q"),
                programme(99L, "a", NOW_MS, NOW_MS + HOUR, "otra fuente")
            )
        )
        respondXml(
            feed(
                ProgrammeSpec("a", NOW_MS + halfHour, NOW_MS + 2 * HOUR, "nuevo a"),
                ProgrammeSpec("a", NOW_MS + 2 * HOUR, NOW_MS + 2 * HOUR + halfHour, "reprogramado a v2"),
                channels = listOf("a", "q")
            )
        )

        val result = pipeline.refresh(src, null, force = true) as EpgIngestPipeline.Result.Promoted

        assertEquals(2, result.replacedActive)
        assertEquals(listOf("histórico a", "nuevo a", "reprogramado a v2", "futuro lejano a"), titles("a"))
        assertEquals(listOf("canal ausente q"), titles("q"))
        assertEquals(listOf("otra fuente"), titles("a", sourceId = 99L))
        assertEquals(NOW_MS + 2 * HOUR + halfHour, db.epgProgrammeDao().getAllForChannel(src.id, "a")[2].endTime)
    }

    @Test
    fun `feed anormalmente reducido se promueve con aviso y conserva lo que no cubre`() = runBlocking {
        db.epgProgrammeDao().insertAll((0 until 600).map { i -> programme(src.id, "c$i", NOW_MS + DAY, NOW_MS + DAY + HOUR, "viejo $i") })
        respondXml(feed(ProgrammeSpec("c0", NOW_MS, NOW_MS + HOUR, "nuevo c0")))

        val result = pipeline.refresh(src, null, force = true) as EpgIngestPipeline.Result.Promoted

        assertEquals(1, result.warnings.size)
        assertEquals(601, db.epgProgrammeDao().countBySource(src.id))
        assertEquals(listOf("nuevo c0", "viejo 0"), titles("c0"))
    }

    // ---------------------------------------------------------------------------------------
    // Errores: los datos activos quedan intactos, staging y temporales limpios
    // ---------------------------------------------------------------------------------------

    private suspend fun seedActive() {
        db.epgProgrammeDao().insertAll(listOf(programme(src.id, "a", NOW_MS, NOW_MS + HOUR, "activo")))
        db.epgChannelDao().insertAll(listOf(com.trama.trama.data.local.entities.EpgChannelEntity(src.id, "a", "A", null)))
    }

    private suspend fun assertActiveIntactAndClean() {
        assertEquals(listOf("activo"), titles("a"))
        assertEquals(1, db.epgChannelDao().countBySource(src.id))
        assertEquals(0, db.epgProgrammeStagingDao().countAll())
        assertEquals(emptyList<File>(), partFiles())
    }

    @Test
    fun `XML truncado se rechaza sin tocar los datos activos`() = runBlocking {
        seedActive()
        val full = feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "completo"), ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "cortado"))
        respondXml(full.substring(0, full.indexOf("<title>cortado") + 10))

        val result = pipeline.refresh(src, null, force = true)

        assertTrue(result.toString(), result is EpgIngestPipeline.Result.Rejected)
        assertActiveIntactAndClean()
        assertFalse(diskCache.payloadFile(src.id).exists())
    }

    @Test
    fun `documento sin programas se rechaza y conserva lo anterior`() = runBlocking {
        seedActive()
        respondXml(xmltv(channels = listOf("a"), programmes = emptyList()))

        val result = pipeline.refresh(src, null, force = true)

        assertTrue(result is EpgIngestPipeline.Result.Rejected)
        assertActiveIntactAndClean()
    }

    @Test
    fun `documento sin canales se rechaza y conserva lo anterior`() = runBlocking {
        seedActive()
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "x"), channels = emptyList()))

        val result = pipeline.refresh(src, null, force = true)

        assertTrue(result is EpgIngestPipeline.Result.Rejected)
        assertActiveIntactAndClean()
    }

    @Test
    fun `fallo de red devuelve Failed reintentable sin tocar nada`() = runBlocking {
        seedActive()
        fetcher.responder = { FakeFetcher.Response.Fail(EpgLoadException("No se pudo descargar la guía EPG", IOException("timeout"))) }

        val result = pipeline.refresh(src, null, force = true)

        assertEquals(EpgIngestPipeline.Result.Failed("No se pudo descargar la guía EPG", retryable = true), result)
        assertActiveIntactAndClean()
    }

    @Test
    fun `origen inválido devuelve Failed no reintentable`() = runBlocking {
        fetcher.responder = { FakeFetcher.Response.Fail(EpgLoadException("Origen EPG no soportado: x")) }

        val result = pipeline.refresh(src, null, force = true) as EpgIngestPipeline.Result.Failed

        assertFalse(result.retryable)
    }

    @Test
    fun `fuente deshabilitada o sin URL no descarga nada`() = runBlocking {
        assertTrue(pipeline.refresh(src.copy(enabled = false), null, force = true) is EpgIngestPipeline.Result.Skipped)
        assertTrue(pipeline.refresh(src.copy(url = " "), null, force = true) is EpgIngestPipeline.Result.Skipped)
        assertEquals(0, fetcher.fetches)
    }

    @Test
    fun `sin force respeta el intervalo de actualización y con force lo ignora`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")))
        // Un commit de hace dos días (la política de intervalo usa el reloj real).
        clockMs = System.currentTimeMillis() - 2 * DAY
        assertTrue(pipeline.refresh(src, null, force = true) is EpgIngestPipeline.Result.Promoted)

        // Toca refrescar: 2 días >= intervalo de 24 h.
        clockMs = System.currentTimeMillis()
        assertTrue(pipeline.refresh(src, null, force = false) is EpgIngestPipeline.Result.Promoted)
        assertEquals(2, fetcher.fetches)

        // Recién refrescada: sin force no toca; con force sí.
        clockMs += HOUR
        assertEquals(EpgIngestPipeline.Result.NotDue, pipeline.refresh(src, null, force = false))
        assertEquals(2, fetcher.fetches)
        assertTrue(pipeline.refresh(src, null, force = true) is EpgIngestPipeline.Result.Promoted)
        assertEquals(3, fetcher.fetches)
    }

    @Test
    fun `un reloj puesto hacia atrás no bloquea los refrescos (AlreadyFresh está acotado)`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")))
        assertTrue(pipeline.refresh(src, null, force = true) is EpgIngestPipeline.Result.Promoted)

        // El dispositivo retrocede dos días: fetchedAt queda "en el futuro".
        clockMs -= 2 * DAY
        assertTrue(pipeline.refresh(src, null, force = true) is EpgIngestPipeline.Result.Promoted)
        assertEquals(2, fetcher.fetches)
    }

    // ---------------------------------------------------------------------------------------
    // 304 / condicionales
    // ---------------------------------------------------------------------------------------

    @Test
    fun `304 no parsea ni toca programas, renueva fetchedAt, purga retención y no sella un intento nuevo`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")), etag = "\"v1\"")
        val firstToken = clockMs
        pipeline.refresh(src, null, force = true)
        // Programa caducado que la purga debe retirar en el 304.
        val cutoff = clockMs - src.cacheRetentionHours * HOUR
        db.epgProgrammeDao().insertAll(listOf(programme(src.id, "a", cutoff - 2 * HOUR, cutoff - HOUR, "caducado")))
        fetcher.responder = { FakeFetcher.Response.NotModified }
        clockMs += HOUR

        val result = pipeline.refresh(src, null, force = true)

        assertEquals(EpgIngestPipeline.Result.NotModified, result)
        assertEquals(EpgLoader.ConditionalHeaders("\"v1\"", null), fetcher.conditionals.last())
        assertEquals(listOf("a1"), titles("a"))
        val meta = diskCache.committedMetadata(src)!!
        assertEquals(clockMs, meta.fetchedAt)
        assertEquals(firstToken, meta.committedFetchStartedAt)
        assertEquals("\"v1\"", meta.etag)
        assertEquals(emptyList<File>(), partFiles())
    }

    @Test
    fun `no envía condicionales si Room no tiene programas de la fuente - fuerza ingesta completa`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")), etag = "\"v1\"")
        pipeline.refresh(src, null, force = true)
        db.epgProgrammeDao().deleteBySource(src.id)
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1 de nuevo")), etag = "\"v1\"")
        clockMs += HOUR

        val result = pipeline.refresh(src, null, force = true)

        assertNull(fetcher.conditionals.last())
        assertTrue(result is EpgIngestPipeline.Result.Promoted)
        assertEquals(listOf("a1 de nuevo"), titles("a"))
    }

    @Test
    fun `no envía condicionales si cambió el timeShift - reingiere con el desfase nuevo`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")), etag = "\"v1\"")
        pipeline.refresh(src, null, force = true)
        val shifted = src.copy(timeShift = 60)
        clockMs += HOUR

        val result = pipeline.refresh(shifted, null, force = true)

        assertNull(fetcher.conditionals.last())
        assertTrue(result is EpgIngestPipeline.Result.Promoted)
        // La fila nueva lleva el desfase. La antigua (NOW..NOW+1h) termina EXACTAMENTE en el
        // minStart de la cobertura nueva (NOW+1h), así que por la semántica de bordes aprobada no
        // solapa y se conserva: limitación conocida de un cambio de timeShift en los extremos de
        // la cobertura (la purga de retención o el siguiente feed la retiran).
        assertEquals(listOf(NOW_MS, NOW_MS + HOUR), db.epgProgrammeDao().getAllForChannel(src.id, "a").map { it.startTime })
        assertEquals(60, diskCache.committedMetadata(shifted)!!.timeShiftMinutes)
    }

    @Test
    fun `sin validadores del servidor no hay petición condicional`() = runBlocking {
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1")))
        pipeline.refresh(src, null, force = true)
        clockMs += HOUR

        pipeline.refresh(src, null, force = true)

        assertNull(fetcher.conditionals.last())
    }

    // ---------------------------------------------------------------------------------------
    // Concurrencia
    // ---------------------------------------------------------------------------------------

    @Test
    fun `una descarga antigua que termina después de una más reciente se descarta`() = runBlocking {
        val oldXml = feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "antiguo"))
        val newXml = feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "reciente"))
        val releaseOld = CompletableDeferred<Unit>()
        val oldFetcher = FakeFetcher().apply { responder = { releaseOld.await(); FakeFetcher.Response.Xml(oldXml) } }
        val newFetcher = FakeFetcher().apply { responder = { FakeFetcher.Response.Xml(newXml) } }
        // Dos instancias (no comparten mutex): simula un llamador fuera del mutex del pipeline.
        val oldPipeline = newPipeline(oldFetcher) { 1_000L }
        val newPipeline = newPipeline(newFetcher) { 2_000L }

        val oldResult = async(Dispatchers.Default) { oldPipeline.refresh(src, null, force = true) }
        val newResult = newPipeline.refresh(src, null, force = true)
        releaseOld.complete(Unit)
        val old = withTimeout(10_000) { oldResult.await() }

        assertTrue(newResult is EpgIngestPipeline.Result.Promoted)
        assertTrue(old.toString(), old is EpgIngestPipeline.Result.Discarded)
        assertEquals(listOf("reciente"), titles("a"))
        assertEquals(0, db.epgProgrammeStagingDao().countAll())
        assertEquals(2_000L, diskCache.committedMetadata(src)!!.committedFetchStartedAt)
        assertEquals(emptyList<File>(), partFiles())
    }

    @Test
    fun `dos refresh simultáneos de la misma fuente se serializan y el segundo no repite la descarga`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val xml = feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "a1"))
        var first = true
        fetcher.responder = {
            if (first) { first = false; release.await() }
            FakeFetcher.Response.Xml(xml)
        }

        val r1 = async(Dispatchers.Default) { pipeline.refresh(src, null, force = true) }
        // Garantiza que el primero ya tiene el mutex antes de pedir el segundo.
        withTimeout(10_000) { while (fetcher.fetches == 0) kotlinx.coroutines.delay(5) }
        val r2 = async(Dispatchers.Default) { pipeline.refresh(src, null, force = true) }
        kotlinx.coroutines.delay(50)
        assertEquals(1, fetcher.fetches)
        release.complete(Unit)

        val results = withTimeout(10_000) { listOf(r1.await(), r2.await()) }

        assertTrue(results[0] is EpgIngestPipeline.Result.Promoted)
        assertEquals(EpgIngestPipeline.Result.AlreadyFresh, results[1])
        assertEquals(1, fetcher.fetches)
        assertEquals(listOf("a1"), titles("a"))
        assertEquals(0, db.epgProgrammeStagingDao().countAll())
    }

    @Test
    fun `el staging de una fuente no interfiere con el de otra`() = runBlocking {
        val other = source(id = 8L)
        val release = CompletableDeferred<Unit>()
        val otherDone = CompletableDeferred<Unit>()
        val stagedWhileOtherPromoted = CompletableDeferred<Int>()
        fetcher.responder = { FakeFetcher.Response.Xml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "de la 7"), ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "de la 7 bis"))) }
        val otherFetcher = FakeFetcher().apply { responder = { FakeFetcher.Response.Xml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "de la 8"))) } }
        val otherPipeline = newPipeline(otherFetcher) { clockMs }
        pipeline.beforeSwapHook = { sourceId, token ->
            if (sourceId == src.id) {
                release.complete(Unit)
                otherDone.await()
                stagedWhileOtherPromoted.complete(db.epgProgrammeStagingDao().countIngest(sourceId, token))
            }
        }

        val r7 = async(Dispatchers.Default) { pipeline.refresh(src, null, force = true) }
        withTimeout(10_000) { release.await() }
        val r8 = otherPipeline.refresh(other, null, force = true)
        otherDone.complete(Unit)
        withTimeout(10_000) { r7.await() }

        assertTrue(r8 is EpgIngestPipeline.Result.Promoted)
        assertTrue(r7.await() is EpgIngestPipeline.Result.Promoted)
        assertEquals(2, stagedWhileOtherPromoted.await())
        assertEquals(listOf("de la 7", "de la 7 bis"), titles("a"))
        assertEquals(listOf("de la 8"), titles("a", sourceId = other.id))
        assertEquals(0, db.epgProgrammeStagingDao().countAll())
    }

    // ---------------------------------------------------------------------------------------
    // Staging invisible y swap atómico
    // ---------------------------------------------------------------------------------------

    @Test
    fun `el staging no es visible en la tabla activa hasta el swap`() = runBlocking {
        seedActive()
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "nuevo"), ProgrammeSpec("a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "nuevo 2")))
        var activeDuringStaging = -1
        var stagedDuringStaging = -1
        pipeline.beforeSwapHook = { sourceId, token ->
            activeDuringStaging = db.epgProgrammeDao().countBySource(sourceId)
            stagedDuringStaging = db.epgProgrammeStagingDao().countIngest(sourceId, token)
        }

        pipeline.refresh(src, null, force = true)

        assertEquals(1, activeDuringStaging)
        assertEquals(2, stagedDuringStaging)
        assertEquals(listOf("nuevo", "nuevo 2"), titles("a"))
    }

    @Test
    fun `atomicidad - ningún lector con snapshot coherente ve mezcla de datos antiguos y nuevos`() = runBlocking {
        val n = 1_500
        db.epgProgrammeDao().insertAll((0 until n).map { i -> programme(src.id, "a", NOW_MS + i * HOUR, NOW_MS + (i + 1) * HOUR, "old $i") })
        respondXml(feed(*(0 until n).map { i -> ProgrammeSpec("a", NOW_MS + i * HOUR, NOW_MS + (i + 1) * HOUR, "new $i") }.toTypedArray()))

        suspend fun snapshot(): Pair<Int, Int> = db.withTransaction {
            val rows = db.epgProgrammeDao().getAllForChannel(src.id, "a")
            rows.count { it.title.startsWith("old") } to rows.count { it.title.startsWith("new") }
        }

        assertEquals(n to 0, snapshot())
        val writerDone = AtomicBoolean(false)
        val violations = mutableListOf<Pair<Int, Int>>()
        val snapshots = mutableListOf<Pair<Int, Int>>()
        val reader = launch(Dispatchers.Default) {
            while (!writerDone.get()) {
                val s = snapshot()
                snapshots += s
                if (s != (n to 0) && s != (0 to n)) violations += s
            }
        }
        val result = pipeline.refresh(src, null, force = true)
        writerDone.set(true)
        withTimeout(30_000) { reader.join() }

        assertTrue(result is EpgIngestPipeline.Result.Promoted)
        assertEquals(0 to n, snapshot())
        assertTrue("snapshots incoherentes: $violations", violations.isEmpty())
        assertTrue("el lector no llegó a observar nada", snapshots.isNotEmpty())
    }

    // ---------------------------------------------------------------------------------------
    // Retención, lotes y huérfanos
    // ---------------------------------------------------------------------------------------

    @Test
    fun `la retención purga solo endTime anterior al corte en el mismo swap`() = runBlocking {
        val cutoff = clockMs - src.cacheRetentionHours * HOUR
        db.epgProgrammeDao().insertAll(
            listOf(
                programme(src.id, "a", cutoff - 2 * HOUR, cutoff - HOUR, "caducado"),
                programme(src.id, "a", cutoff - HOUR, cutoff + HOUR, "cruza el corte"),
                programme(src.id, "z", cutoff - 2 * HOUR, cutoff - HOUR, "caducado z")
            )
        )
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "nuevo")))

        pipeline.refresh(src, null, force = true)

        assertEquals(listOf("cruza el corte", "nuevo"), titles("a"))
        assertEquals(emptyList<String>(), titles("z"))
    }

    @Test
    fun `retención menor o igual a cero - ingiere igual, sin purga y sin dejar payload ni metadatos`() = runBlocking {
        val noRetention = src.copy(cacheRetentionHours = 0)
        db.epgProgrammeDao().insertAll(listOf(programme(src.id, "a", NOW_MS - 400 * DAY, NOW_MS - 400 * DAY + HOUR, "antiquísimo")))
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "nuevo")))

        val result = pipeline.refresh(noRetention, null, force = true)

        assertTrue(result is EpgIngestPipeline.Result.Promoted)
        assertEquals(listOf("antiquísimo", "nuevo"), titles("a"))
        assertFalse(diskCache.payloadFile(src.id).exists())
        assertNull(diskCache.committedMetadata(noRetention))
        assertEquals(emptyList<File>(), partFiles())
    }

    @Test
    fun `los programas se escriben por lotes acotados - nunca el documento entero`() = runBlocking {
        val observing = BatchObservingStagingDao(db.epgProgrammeStagingDao())
        val batched = newPipeline(fetcher, stagingDao = observing) { clockMs }
        respondXml(feed(*(0 until 350).map { i -> ProgrammeSpec("a", NOW_MS + i * HOUR, NOW_MS + (i + 1) * HOUR, "p$i") }.toTypedArray()))

        val result = batched.refresh(src, null, force = true) as EpgIngestPipeline.Result.Promoted

        assertEquals(350, result.programmes)
        assertEquals(100, observing.maxBatch)
        assertEquals(4, observing.inserts)
        assertEquals(350, db.epgProgrammeDao().countBySource(src.id))
    }

    @Test
    fun `cleanOrphans vacía el staging y borra los temporales de un proceso anterior`() = runBlocking {
        db.epgProgrammeStagingDao().insertAll(listOf(staged(3L, 123L, "a", NOW_MS, NOW_MS + HOUR), staged(4L, 456L, "b", NOW_MS, NOW_MS + HOUR)))
        val orphanPart = diskCache.newPartFile(3L)
        val payload = diskCache.payloadFile(3L).apply { writeText("<tv/>") }
        assertTrue(orphanPart.isFile)

        pipeline.cleanOrphans()

        assertEquals(0, db.epgProgrammeStagingDao().countAll())
        assertFalse(orphanPart.exists())
        assertTrue("el payload promovido no es un huérfano", payload.isFile)
    }

    @Test
    fun `un fallo al promover deja los datos activos intactos y devuelve Failed`() = runBlocking {
        seedActive()
        respondXml(feed(ProgrammeSpec("a", NOW_MS, NOW_MS + HOUR, "nuevo")))
        pipeline.beforeSwapHook = { _, _ -> db.close() }

        val result = pipeline.refresh(src, null, force = true)

        assertTrue(result.toString(), result is EpgIngestPipeline.Result.Failed)
        // Reabrir no es posible con una BD en memoria cerrada: solo comprobamos que no se selló disco.
        assertFalse(diskCache.payloadFile(src.id).exists())
        assertNull(diskCache.committedMetadata(src))
        assertEquals(emptyList<File>(), partFiles())
    }
}

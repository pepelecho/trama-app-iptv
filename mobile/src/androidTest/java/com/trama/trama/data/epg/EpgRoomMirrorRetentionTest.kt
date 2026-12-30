package com.trama.trama.data.epg

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvDocument
import com.trama.trama.data.model.epg.XmlTvProgramme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Prueba end-to-end (Room real, en memoria) de la retención histórica de EPG descrita en el
 * cambio de `EpgRoomMirror`/`EpgProgrammeDao`. No pasa por `XmlTvParser` (evita el problema
 * conocido de `XmlPullParserFactory` en JVM plana) — construye `XmlTvDocument` directamente,
 * que es exactamente lo que `EpgRoomMirror.mirror()` recibe en producción.
 *
 * El paso del tiempo se simula pasando distintos `retentionCutoffMillis` a
 * [EpgRoomMirror.mirrorAsync] — el mismo valor que en producción calcula
 * `XmlTvParseOptions.forSource(source, nowMillis)`, aquí bajo control directo del test.
 */
@RunWith(AndroidJUnit4::class)
class EpgRoomMirrorRetentionTest {

    private lateinit var db: TramaDatabase
    private lateinit var mirror: EpgRoomMirror
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val now = Instant.parse("2026-08-08T18:00:00Z")
    private val retentionHours = 168L // 7 días
    private val cutoff = now.toEpochMilli() - retentionHours * 3_600_000L

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, TramaDatabase::class.java).build()
        mirror = EpgRoomMirror(scope, db, db.epgChannelDao(), db.epgAliasDao(), db.epgProgrammeDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun xmlTime(instant: Instant): String {
        val formatted = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        return "$formatted +0000"
    }

    private fun channel(id: String) = XmlTvChannel(id = id, displayNames = listOf("Canal $id"))

    private fun programme(
        channelId: String,
        start: Instant,
        end: Instant,
        title: String
    ) = XmlTvProgramme(
        channelId = channelId,
        start = xmlTime(start),
        stop = xmlTime(end),
        title = title
    )

    /** Igual que la llamada real de `EpgLoader`, pero esperando el `Job` para que el test sea
     * determinista en vez de depender de temporización. */
    private fun mirrorNow(
        sourceId: Long,
        document: XmlTvDocument,
        retentionCutoffMillis: Long? = cutoff
    ) = runBlocking {
        mirror.mirrorAsync(sourceId, document, timeShiftMinutes = 0, retentionCutoffMillis).join()
    }

    private fun titlesFor(sourceId: Long, channelId: String): List<String> = runBlocking {
        db.epgProgrammeDao().getAllForChannel(sourceId, channelId).map { it.title }
    }

    // ---------------------------------------------------------------------
    // 1. Programa histórico que desaparece del proveedor pero sigue en retención
    // ---------------------------------------------------------------------

    @Test
    fun historicalProgrammeSurvivesWhenProviderStopsSendingIt() {
        val programA = programme(
            channelId = "ch1",
            start = now.minusSeconds(3 * 24 * 3600),
            end = now.minusSeconds(3 * 24 * 3600 - 3600),
            title = "Programa A"
        )

        // Primera actualización: llega A.
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(programA)))
        assertEquals(listOf("Programa A"), titlesFor(1L, "ch1"))

        // Segunda actualización: el proveedor ya NO envía A.
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), emptyList()))

        assertEquals(
            "El programa histórico no debe desaparecer solo porque el proveedor dejó de enviarlo",
            listOf("Programa A"),
            titlesFor(1L, "ch1")
        )
    }

    // ---------------------------------------------------------------------
    // 2. Ese mismo programa, cuando de verdad supera la retención, sí se elimina
    // ---------------------------------------------------------------------

    @Test
    fun historicalProgrammeIsDeletedOnceItTrulyExceedsRetention() {
        val programA = programme(
            channelId = "ch1",
            start = now.minusSeconds(3 * 24 * 3600),
            end = now.minusSeconds(3 * 24 * 3600 - 3600),
            title = "Programa A"
        )
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(programA)))
        assertEquals(listOf("Programa A"), titlesFor(1L, "ch1"))

        // Simula el paso de más de 7 días: el "ahora" avanza, así que el corte de retención
        // también — ahora sí es posterior al endTime de A.
        val muchLater = now.plusSeconds(10 * 24 * 3600)
        val laterCutoff = muchLater.toEpochMilli() - retentionHours * 3_600_000L
        assertTrue("El nuevo corte debe haber superado el fin de A", laterCutoff > programA.let {
            XmlTvDateTimeParser.parseToEpochMillis(it.stop, 0)!!
        })

        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), emptyList()), retentionCutoffMillis = laterCutoff)

        assertEquals(
            "Un programa que ya superó la retención debe eliminarse",
            emptyList<String>(),
            titlesFor(1L, "ch1")
        )
    }

    // ---------------------------------------------------------------------
    // 3. Escenario A/B/C/D: un programa que falta en el XMLTV nuevo no debe borrarse
    //    solo por ausencia, si sigue dentro de la retención
    // ---------------------------------------------------------------------

    @Test
    fun programmeMissingFromNewXmlTvIsNotDeletedWhileWithinRetention() {
        val base = now.minusSeconds(2 * 3600)
        fun p(letter: String, offsetHours: Long) = programme(
            channelId = "ch1",
            start = base.plusSeconds(offsetHours * 3600),
            end = base.plusSeconds(offsetHours * 3600 + 1800),
            title = letter
        )
        val a = p("A", 0)
        val b = p("B", 1)
        val c = p("C", 2)
        val d = p("D", 3)

        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(a, b, c, d)))
        assertEquals(setOf("A", "B", "C", "D"), titlesFor(1L, "ch1").toSet())

        // El XMLTV nuevo ya no trae C.
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(a, b, d)))

        assertEquals(
            "C debe permanecer: sigue dentro de la retención aunque no venga en el XMLTV nuevo",
            setOf("A", "B", "C", "D"),
            titlesFor(1L, "ch1").toSet()
        )
    }

    // ---------------------------------------------------------------------
    // 4. Refresco repetido del mismo XMLTV: sin duplicados
    // ---------------------------------------------------------------------

    @Test
    fun reprocessingTheSameXmlTvDoesNotCreateDuplicates() {
        val doc = XmlTvDocument(
            listOf(channel("ch1")),
            listOf(
                programme("ch1", now.minusSeconds(3600), now.plusSeconds(3600), "En emisión"),
                programme("ch1", now.plusSeconds(7200), now.plusSeconds(10800), "Siguiente")
            )
        )

        mirrorNow(1L, doc)
        val countAfterFirst = runBlocking { db.epgProgrammeDao().countBySource(1L) }
        assertEquals(2, countAfterFirst)

        // Se procesa exactamente el mismo XMLTV dos veces más.
        mirrorNow(1L, doc)
        mirrorNow(1L, doc)

        val countAfterRepeats = runBlocking { db.epgProgrammeDao().countBySource(1L) }
        assertEquals(
            "Procesar el mismo XMLTV varias veces no debe duplicar filas",
            2,
            countAfterRepeats
        )
    }

    // ---------------------------------------------------------------------
    // 5. Actualización de un programa existente (mismo slot, datos distintos)
    // ---------------------------------------------------------------------

    @Test
    fun existingProgrammeIsUpdatedWhenProviderChangesItsData() {
        val start = now.plusSeconds(3600)
        mirrorNow(
            1L,
            XmlTvDocument(
                listOf(channel("ch1")),
                listOf(programme("ch1", start, start.plusSeconds(3600), "Título original"))
            )
        )
        assertEquals(listOf("Título original"), titlesFor(1L, "ch1"))

        // Mismo canal, mismo startTime, pero el proveedor cambió el título y alargó el fin.
        mirrorNow(
            1L,
            XmlTvDocument(
                listOf(channel("ch1")),
                listOf(programme("ch1", start, start.plusSeconds(5400), "Título actualizado"))
            )
        )

        val stored = runBlocking { db.epgProgrammeDao().getAllForChannel(1L, "ch1") }
        assertEquals("Debe seguir habiendo una sola fila para ese slot", 1, stored.size)
        assertEquals("Título actualizado", stored.first().title)
        assertEquals(start.plusSeconds(5400).toEpochMilli(), stored.first().endTime)
    }

    // ---------------------------------------------------------------------
    // 6. Programación futura: no se acota aunque la retención sea corta
    // ---------------------------------------------------------------------

    @Test
    fun futureProgrammesAreKeptRegardlessOfRetentionWindow() {
        val offsetsDays = listOf(1L, 3L, 7L, 10L, 14L)
        val futureProgrammes = offsetsDays.map { days ->
            val start = now.plusSeconds(days * 24 * 3600)
            programme("ch1", start, start.plusSeconds(3600), "Futuro +${days}d")
        }

        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), futureProgrammes))

        assertEquals(
            "Toda la programación futura debe conservarse, incluida la de +14 días con retención de 7",
            offsetsDays.map { "Futuro +${it}d" }.toSet(),
            titlesFor(1L, "ch1").toSet()
        )
    }

    // ---------------------------------------------------------------------
    // 7 y 8. Programa en emisión / criterio basado en endTime, no en startTime
    // ---------------------------------------------------------------------

    @Test
    fun currentlyAiringProgrammeSurvivesEvenIfItStartedBeforeTheRetentionCutoff() {
        // Empezó hace 8 días (más allá de la retención de 7 si se mirara startTime), pero sigue
        // en emisión: termina dentro de una hora. El criterio real es endTime, así que no debe
        // borrarse.
        val start = now.minusSeconds(8 * 24 * 3600)
        val end = now.plusSeconds(3600)
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(programme("ch1", start, end, "Maratón"))))

        assertEquals(listOf("Maratón"), titlesFor(1L, "ch1"))

        // Aplicar la purga explícita con el corte actual no debe tocarlo: su endTime es futuro.
        runBlocking { db.epgProgrammeDao().deleteExpired(1L, cutoff) }

        assertEquals(
            "Un programa en emisión no debe borrarse por deleteExpired mientras endTime sea futuro",
            listOf("Maratón"),
            titlesFor(1L, "ch1")
        )
    }

    @Test
    fun expiredProgrammeIsRemovedByDeleteExpiredRegardlessOfXmlTvContent() {
        val start = now.minusSeconds(9 * 24 * 3600)
        val end = now.minusSeconds(8 * 24 * 3600)
        // Se inserta con la purga automática desactivada (retentionCutoffMillis = null) a
        // propósito: el programa ya nace "caducado" respecto al corte de 7 días, así que si se
        // insertara con la purga habitual de mirrorNow ya no estaría al comprobar la primera
        // aserción — aquí se quiere aislar deleteExpired() como paso separado y observable.
        mirrorNow(
            1L,
            XmlTvDocument(listOf(channel("ch1")), listOf(programme("ch1", start, end, "Caducado"))),
            retentionCutoffMillis = null
        )
        assertEquals(listOf("Caducado"), titlesFor(1L, "ch1"))

        runBlocking { db.epgProgrammeDao().deleteExpired(1L, cutoff) }

        assertEquals(
            "endTime < cutoff (8 días > 7 de retención): debe eliminarse",
            emptyList<String>(),
            titlesFor(1L, "ch1")
        )
    }

    // ---------------------------------------------------------------------
    // Aislamiento por sourceId: dos fuentes con el mismo channelId/startTime no se mezclan
    // ---------------------------------------------------------------------

    @Test
    fun retentionAndUpsertAreScopedPerSourceId() {
        val start = now.plusSeconds(3600)
        val sameSlotDifferentSources = listOf(1L, 2L).map { sourceId ->
            sourceId to programme("ch1", start, start.plusSeconds(3600), "Fuente $sourceId")
        }

        sameSlotDifferentSources.forEach { (sourceId, p) ->
            mirrorNow(sourceId, XmlTvDocument(listOf(channel("ch1")), listOf(p)))
        }

        assertEquals(listOf("Fuente 1"), titlesFor(1L, "ch1"))
        assertEquals(listOf("Fuente 2"), titlesFor(2L, "ch1"))

        // Purgar por retención en la fuente 1 con un corte que caduque su historial no debe
        // tocar la fuente 2.
        val expiredProgramme = programme(
            "ch1",
            now.minusSeconds(9 * 24 * 3600),
            now.minusSeconds(8 * 24 * 3600),
            "Viejo fuente 1"
        )
        mirrorNow(1L, XmlTvDocument(listOf(channel("ch1")), listOf(expiredProgramme)))
        runBlocking { db.epgProgrammeDao().deleteExpired(1L, cutoff) }

        assertEquals(
            "La purga de la fuente 1 no debe afectar a la fuente 2",
            listOf("Fuente 2"),
            titlesFor(2L, "ch1")
        )
        assertNull(
            "El programa caducado de la fuente 1 sí debe haberse ido",
            runBlocking { db.epgProgrammeDao().getAllForChannel(1L, "ch1") }
                .firstOrNull { it.title == "Viejo fuente 1" }
        )
    }
}

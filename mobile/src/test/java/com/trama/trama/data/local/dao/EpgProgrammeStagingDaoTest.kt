package com.trama.trama.data.local.dao

import com.trama.trama.data.epg.EpgRoomTestSupport
import com.trama.trama.data.epg.EpgRoomTestSupport.DAY
import com.trama.trama.data.epg.EpgRoomTestSupport.HOUR
import com.trama.trama.data.epg.EpgRoomTestSupport.NOW_MS
import com.trama.trama.data.epg.EpgRoomTestSupport.programme
import com.trama.trama.data.epg.EpgRoomTestSupport.staged
import com.trama.trama.data.epg.EpgTestDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reestructuración de la guía, Etapa 1: semántica EXACTA de la sustitución por cobertura por
 * canal ([EpgProgrammeStagingDao.deleteActiveCoveredByIngest]) y de la promoción
 * ([EpgProgrammeStagingDao.promoteToActive]), borde a borde.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EpgProgrammeStagingDaoTest {

    private lateinit var db: EpgTestDatabase
    private lateinit var active: EpgProgrammeDao
    private lateinit var staging: EpgProgrammeStagingDao

    private val sourceId = 7L
    private val token = 1_000L
    private val halfHour = 30 * 60_000L

    @Before
    fun setUp() {
        db = EpgRoomTestSupport.newInMemoryDatabase()
        active = db.epgProgrammeDao()
        staging = db.epgProgrammeStagingDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** Cobertura del canal "a" en staging: [NOW, NOW + 3h) -- dos programas con un hueco entre medias. */
    private suspend fun stageCoverageA() {
        staging.insertAll(
            listOf(
                staged(sourceId, token, "a", NOW_MS, NOW_MS + HOUR, "nuevo 1"),
                staged(sourceId, token, "a", NOW_MS + 2 * HOUR, NOW_MS + 3 * HOUR, "nuevo 2")
            )
        )
    }

    @Test
    fun `borde inferior - un programa que termina exactamente en minStart NO se borra`() = runBlocking {
        active.insertAll(listOf(programme(sourceId, "a", NOW_MS - HOUR, NOW_MS, "termina en minStart")))
        stageCoverageA()

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)

        assertEquals(0, deleted)
        assertEquals(listOf("termina en minStart"), active.getAllForChannel(sourceId, "a").map { it.title })
    }

    @Test
    fun `borde superior - un programa que empieza exactamente en maxEnd NO se borra`() = runBlocking {
        active.insertAll(listOf(programme(sourceId, "a", NOW_MS + 3 * HOUR, NOW_MS + 4 * HOUR, "empieza en maxEnd")))
        stageCoverageA()

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)

        assertEquals(0, deleted)
        assertEquals(listOf("empieza en maxEnd"), active.getAllForChannel(sourceId, "a").map { it.title })
    }

    @Test
    fun `solape parcial por cualquiera de los dos extremos SÍ se borra`() = runBlocking {
        active.insertAll(
            listOf(
                programme(sourceId, "a", NOW_MS - halfHour, NOW_MS + halfHour, "solapa el inicio"),
                programme(sourceId, "a", NOW_MS + 3 * HOUR - halfHour, NOW_MS + 4 * HOUR, "solapa el fin")
            )
        )
        stageCoverageA()

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)

        assertEquals(2, deleted)
        assertEquals(emptyList<String>(), active.getAllForChannel(sourceId, "a").map { it.title })
    }

    @Test
    fun `dentro de la cobertura - fantasmas, reprogramaciones y huecos del feed se sustituyen`() = runBlocking {
        active.insertAll(
            listOf(
                // El proveedor ya no lo envía (fantasma): dentro de cobertura -> fuera.
                programme(sourceId, "a", NOW_MS + halfHour, NOW_MS + HOUR, "fantasma"),
                // Mismo inicio que "nuevo 2" pero otra duración/título: lo sustituye el feed.
                programme(sourceId, "a", NOW_MS + 2 * HOUR, NOW_MS + 2 * HOUR + halfHour, "reprogramado"),
                // Cae en el hueco del feed (NOW+1h..NOW+2h): el feed es autoritativo en toda su
                // cobertura, así que también se retira (mejor "sin información" que un fantasma).
                programme(sourceId, "a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "en el hueco")
            )
        )
        stageCoverageA()

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)
        staging.promoteToActive(sourceId, token)

        assertEquals(3, deleted)
        assertEquals(listOf("nuevo 1", "nuevo 2"), active.getAllForChannel(sourceId, "a").map { it.title })
        val nuevo2 = active.getAllForChannel(sourceId, "a").last()
        assertEquals(NOW_MS + 3 * HOUR, nuevo2.endTime)
    }

    @Test
    fun `fuera de la cobertura - histórico y futuro lejano del mismo canal se conservan`() = runBlocking {
        active.insertAll(
            listOf(
                programme(sourceId, "a", NOW_MS - 5 * DAY, NOW_MS - 5 * DAY + HOUR, "histórico"),
                programme(sourceId, "a", NOW_MS + 3 * DAY, NOW_MS + 3 * DAY + HOUR, "futuro lejano")
            )
        )
        stageCoverageA()

        staging.deleteActiveCoveredByIngest(sourceId, token)
        staging.promoteToActive(sourceId, token)

        assertEquals(
            listOf("histórico", "nuevo 1", "nuevo 2", "futuro lejano"),
            active.getAllForChannel(sourceId, "a").map { it.title }
        )
    }

    @Test
    fun `canal ausente del feed y otra fuente - no se tocan aunque solapen en el tiempo`() = runBlocking {
        active.insertAll(
            listOf(
                programme(sourceId, "q", NOW_MS, NOW_MS + HOUR, "canal ausente"),
                programme(8L, "a", NOW_MS, NOW_MS + HOUR, "otra fuente")
            )
        )
        stageCoverageA()

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)

        assertEquals(0, deleted)
        assertEquals(listOf("canal ausente"), active.getAllForChannel(sourceId, "q").map { it.title })
        assertEquals(listOf("otra fuente"), active.getAllForChannel(8L, "a").map { it.title })
    }

    @Test
    fun `feed reducido - la cobertura de cada canal es la suya, no la de toda la fuente`() = runBlocking {
        // "a" tiene 7 días de datos; el feed trae "a" solo hoy y "b" con 7 días.
        val rows = buildList {
            for (day in 0 until 7) add(programme(sourceId, "a", NOW_MS + day * DAY, NOW_MS + day * DAY + HOUR, "a día $day"))
        }
        active.insertAll(rows)
        staging.insertAll(
            buildList {
                add(staged(sourceId, token, "a", NOW_MS, NOW_MS + HOUR, "a hoy nuevo"))
                for (day in 0 until 7) add(staged(sourceId, token, "b", NOW_MS + day * DAY, NOW_MS + day * DAY + HOUR, "b día $day"))
            }
        )

        val deleted = staging.deleteActiveCoveredByIngest(sourceId, token)
        staging.promoteToActive(sourceId, token)

        // Un DELETE por MIN(startTime) de toda la fuente habría borrado los días 1-6 de "a".
        assertEquals(1, deleted)
        assertEquals(
            listOf("a hoy nuevo", "a día 1", "a día 2", "a día 3", "a día 4", "a día 5", "a día 6"),
            active.getAllForChannel(sourceId, "a").map { it.title }
        )
        assertEquals(7, active.getAllForChannel(sourceId, "b").size)
    }

    @Test
    fun `promoteToActive copia todas las columnas y conserva el índice único`() = runBlocking {
        staging.insertAll(
            listOf(
                EpgRoomTestSupport.staged(sourceId, token, "a", NOW_MS, NOW_MS + HOUR, "título")
                    .copy(description = "desc", category = "cat", titleNormalized = "titulo")
            )
        )

        staging.promoteToActive(sourceId, token)
        // Repetir la promoción no duplica (OR REPLACE sobre (sourceId, channelId, startTime)).
        staging.promoteToActive(sourceId, token)

        val rows = active.getAllForChannel(sourceId, "a")
        assertEquals(1, rows.size)
        assertEquals("desc", rows[0].description)
        assertEquals("cat", rows[0].category)
        assertEquals("titulo", rows[0].titleNormalized)
    }

    @Test
    fun `el staging está aislado por ingestToken - resumen, cobertura, promoción y borrado`() = runBlocking {
        val otherToken = 2_000L
        staging.insertAll(
            listOf(
                staged(sourceId, token, "a", NOW_MS, NOW_MS + HOUR, "mío"),
                staged(sourceId, otherToken, "a", NOW_MS - DAY, NOW_MS + DAY, "de otro intento"),
                staged(sourceId, otherToken, "z", NOW_MS, NOW_MS + HOUR, "de otro intento z")
            )
        )
        active.insertAll(listOf(programme(sourceId, "a", NOW_MS - 2 * HOUR, NOW_MS - HOUR, "solo lo cubre el otro intento")))

        val summary = staging.summarizeIngest(sourceId, token)
        assertEquals(1, summary.programmes)
        assertEquals(1, summary.channelsWithProgrammes)
        assertEquals(NOW_MS, summary.earliestStartMs)
        assertEquals(NOW_MS + HOUR, summary.latestEndMs)
        assertEquals(listOf("a"), staging.coverageByChannel(sourceId, token).map { it.channelId })

        assertEquals(0, staging.deleteActiveCoveredByIngest(sourceId, token))
        staging.promoteToActive(sourceId, token)
        staging.deleteIngest(sourceId, token)

        assertEquals(listOf("solo lo cubre el otro intento", "mío"), active.getAllForChannel(sourceId, "a").map { it.title })
        assertEquals(2, staging.countIngest(sourceId, otherToken))
        assertEquals(0, staging.countIngest(sourceId, token))
    }

    @Test
    fun `summarizeIngest sin filas devuelve ceros y nulos`() = runBlocking {
        val summary = staging.summarizeIngest(sourceId, token)
        assertEquals(0, summary.programmes)
        assertEquals(0, summary.channelsWithProgrammes)
        assertNull(summary.earliestStartMs)
        assertNull(summary.latestEndMs)
    }
}

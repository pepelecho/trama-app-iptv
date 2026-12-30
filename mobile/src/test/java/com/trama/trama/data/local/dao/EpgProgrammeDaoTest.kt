package com.trama.trama.data.local.dao

import com.trama.trama.data.epg.EpgRoomTestSupport
import com.trama.trama.data.epg.EpgRoomTestSupport.DAY
import com.trama.trama.data.epg.EpgRoomTestSupport.HOUR
import com.trama.trama.data.epg.EpgRoomTestSupport.NOW_MS
import com.trama.trama.data.epg.EpgRoomTestSupport.programme
import com.trama.trama.data.epg.EpgTestDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reestructuración de la guía, Etapa 0 (red de seguridad): congela el comportamiento de las
 * consultas de `epg_programmes` que la arquitectura nueva sigue usando tal cual.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EpgProgrammeDaoTest {

    private lateinit var db: EpgTestDatabase
    private lateinit var dao: EpgProgrammeDao

    private val sourceId = 7L

    @Before
    fun setUp() {
        db = EpgRoomTestSupport.newInMemoryDatabase()
        dao = db.epgProgrammeDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `ventana por canales con historial largo devuelve solo lo que solapa`() = runBlocking {
        // 30 días de historial (hasta ayer) de una hora por programa en dos canales.
        val rows = buildList {
            for (day in 30 downTo 2) {
                for (h in 0 until 24) {
                    val start = NOW_MS - day * DAY + h * HOUR
                    add(programme(sourceId, "a", start, start + HOUR))
                    add(programme(sourceId, "b", start, start + HOUR))
                }
            }
            // Empieza antes de la ventana pero sigue dentro de ella: debe salir.
            add(programme(sourceId, "a", NOW_MS - 2 * HOUR, NOW_MS + 2 * HOUR, "largo"))
            // Empieza dentro de la ventana: debe salir.
            add(programme(sourceId, "b", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "b futuro"))
            // Empieza después del fin de la ventana: no.
            add(programme(sourceId, "a", NOW_MS + 5 * HOUR, NOW_MS + 6 * HOUR, "fuera"))
            // Canal no pedido: no.
            add(programme(sourceId, "c", NOW_MS, NOW_MS + HOUR, "otro canal"))
        }
        dao.insertAll(rows)

        val result = dao.getInWindowForChannels(
            sourceId = sourceId,
            channelIds = listOf("a", "b"),
            windowStartMs = NOW_MS - HOUR,
            windowEndMs = NOW_MS + 3 * HOUR,
            maxProgramDurationMs = 48 * HOUR
        )

        assertEquals(listOf("largo", "b futuro"), result.map { it.title })
        assertEquals(listOf("a", "b"), result.map { it.channelId })
    }

    @Test
    fun `deleteExpired purga solo por endTime anterior al corte`() = runBlocking {
        val cutoff = NOW_MS - 2 * DAY
        dao.insertAll(
            listOf(
                programme(sourceId, "a", cutoff - 3 * HOUR, cutoff - 2 * HOUR, "viejo"),
                programme(sourceId, "a", cutoff - HOUR, cutoff + HOUR, "cruza el corte"),
                programme(sourceId, "a", NOW_MS, NOW_MS + HOUR, "reciente"),
                programme(99L, "a", cutoff - 3 * HOUR, cutoff - 2 * HOUR, "otra fuente")
            )
        )

        dao.deleteExpired(sourceId, cutoff)

        val remaining = dao.getAllForChannel(sourceId, "a").map { it.title }
        assertEquals(listOf("cruza el corte", "reciente"), remaining)
        assertEquals(1, dao.countBySource(99L))
    }

    @Test
    fun `insertAll con mismo inicio sustituye (upsert) y con inicio distinto conserva ambos`() = runBlocking {
        dao.insertAll(listOf(programme(sourceId, "a", NOW_MS, NOW_MS + HOUR, "v1")))
        dao.insertAll(listOf(programme(sourceId, "a", NOW_MS, NOW_MS + 2 * HOUR, "v2")))
        dao.insertAll(listOf(programme(sourceId, "a", NOW_MS + 30 * 60_000L, NOW_MS + 2 * HOUR, "movido")))

        val rows = dao.getAllForChannel(sourceId, "a")
        // Comportamiento heredado que la ingesta por staging corrige: el programa "movido" no
        // elimina a "v2" porque el upsert solo casa por startTime. Se congela aquí para que la
        // corrección (EpgIngestPipeline) se pruebe contra esta base.
        assertEquals(listOf("v2", "movido"), rows.map { it.title })
    }
}

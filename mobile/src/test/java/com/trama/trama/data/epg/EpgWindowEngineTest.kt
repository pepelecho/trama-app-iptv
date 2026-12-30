package com.trama.trama.data.epg

import com.trama.trama.data.epg.EpgRoomTestSupport.DAY
import com.trama.trama.data.epg.EpgRoomTestSupport.HOUR
import com.trama.trama.data.epg.EpgRoomTestSupport.NOW_MS
import com.trama.trama.data.epg.EpgRoomTestSupport.programme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reestructuración de la guía, Etapa 1: lectura por ventana libre y rango disponible real. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EpgWindowEngineTest {

    private lateinit var db: EpgTestDatabase
    private lateinit var version: EpgDataVersion
    private lateinit var engine: EpgWindowEngine

    @Before
    fun setUp() {
        db = EpgRoomTestSupport.newInMemoryDatabase()
        version = EpgDataVersion()
        engine = EpgWindowEngine(db.epgProgrammeDao(), version)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `programsFor devuelve solo lo que solapa la ventana, agrupado por ref y ordenado`() = runBlocking {
        db.epgProgrammeDao().insertAll(
            listOf(
                programme(1L, "a", NOW_MS - 3 * DAY, NOW_MS - 3 * DAY + HOUR, "muy antiguo"),
                programme(1L, "a", NOW_MS - 2 * HOUR, NOW_MS + HOUR, "solapa inicio"),
                programme(1L, "a", NOW_MS + HOUR, NOW_MS + 2 * HOUR, "dentro"),
                programme(1L, "a", NOW_MS + 4 * HOUR, NOW_MS + 5 * HOUR, "termina en el fin"),
                programme(1L, "a", NOW_MS + 5 * HOUR, NOW_MS + 6 * HOUR, "empieza en el fin"),
                programme(1L, "b", NOW_MS, NOW_MS + HOUR, "otro canal"),
                programme(2L, "a", NOW_MS, NOW_MS + HOUR, "otra fuente"),
                programme(1L, "sin pedir", NOW_MS, NOW_MS + HOUR, "no pedido")
            )
        )
        val a1 = EpgChannelRef(1L, "a")
        val b1 = EpgChannelRef(1L, "b")
        val a2 = EpgChannelRef(2L, "a")
        val vacío = EpgChannelRef(1L, "vacío")

        val result = engine.programsFor(listOf(a1, b1, a2, vacío), NOW_MS, NOW_MS + 5 * HOUR)

        assertEquals(listOf("solapa inicio", "dentro", "termina en el fin"), result[a1]?.map { it.name })
        assertEquals(listOf("otro canal"), result[b1]?.map { it.name })
        assertEquals(listOf("otra fuente"), result[a2]?.map { it.name })
        assertNull(result[vacío])
        assertEquals(emptyMap<EpgChannelRef, Any>(), engine.programsFor(listOf(a1), NOW_MS, NOW_MS))
        assertEquals(emptyMap<EpgChannelRef, Any>(), engine.programsFor(emptyList(), NOW_MS, NOW_MS + HOUR))
    }

    @Test
    fun `una ventana en el pasado lejano sigue devolviendo datos si Room los tiene`() = runBlocking {
        db.epgProgrammeDao().insertAll(listOf(programme(1L, "a", NOW_MS - 30 * DAY, NOW_MS - 30 * DAY + HOUR, "hace un mes")))

        val result = engine.programsFor(listOf(EpgChannelRef(1L, "a")), NOW_MS - 30 * DAY - HOUR, NOW_MS - 30 * DAY + 2 * HOUR)

        assertEquals(listOf("hace un mes"), result[EpgChannelRef(1L, "a")]?.map { it.name })
    }

    @Test
    fun `availableRange es el rango real de las fuentes pedidas y null sin datos`() = runBlocking {
        assertNull(engine.availableRange(listOf(1L)))
        assertNull(engine.availableRange(emptyList()))

        db.epgProgrammeDao().insertAll(
            listOf(
                programme(1L, "a", NOW_MS - 3 * DAY, NOW_MS - 3 * DAY + HOUR),
                programme(1L, "b", NOW_MS + DAY, NOW_MS + DAY + 2 * HOUR),
                programme(9L, "z", NOW_MS - 10 * DAY, NOW_MS + 10 * DAY)
            )
        )

        assertEquals(EpgAvailableRange(NOW_MS - 3 * DAY, NOW_MS + DAY + 2 * HOUR), engine.availableRange(listOf(1L)))
        assertEquals(EpgAvailableRange(NOW_MS - 10 * DAY, NOW_MS + 10 * DAY), engine.availableRange(listOf(1L, 9L)))
        assertNull(engine.availableRange(listOf(5L)))
    }

    @Test
    fun `expone la versión de datos`() {
        assertEquals(0L, engine.version.value)
        version.bump()
        assertEquals(1L, engine.version.value)
    }
}

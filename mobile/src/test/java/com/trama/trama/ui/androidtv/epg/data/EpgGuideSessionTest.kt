package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.DAY
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationController
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guía EPG canvas, Fase 3: la sesión pagina canales (append-only), carga programas por bloques
 * alrededor de la selección, respeta la cobertura real y sobrevive a versiones nuevas sin
 * resetear nada.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EpgGuideSessionTest {

    private val config = EpgGuideConfig(channelPageSize = 30, channelPageThreshold = 10, programRowsAround = 10, loadCoalesceMs = 40)
    private val block = config.programBlockMs
    private val range = EpgAvailableRange(NOW_MS - 7 * DAY, NOW_MS + 7 * DAY)
    private val log = ArrayList<String>()

    private fun refOf(name: String) = EpgChannelRef(8L, "epg-$name")

    private fun sources(channelCount: Int = 100, withPrograms: Boolean = true): Triple<FakeChannelSource, FakeRefSource, FakeProgramSource> {
        val channels = FakeChannelSource(fakeChannels("c", channelCount))
        val refs = FakeRefSource(refs = channels.channels.associate { it.name to refOf(it.name) })
        val programs = FakeProgramSource(initialVersion = 1L, range = range)
        if (withPrograms) channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY) }
        return Triple(channels, refs, programs)
    }

    private fun TestScope.session(channels: FakeChannelSource, refs: FakeRefSource, programs: FakeProgramSource) =
        EpgGuideSession(config, channels, refs, programs, backgroundScope, StandardTestDispatcher(testScheduler)) { e, f -> log += "$e $f" }

    private fun TestScope.settle(ms: Long = 1_000) { testScheduler.advanceTimeBy(ms); testScheduler.runCurrent() }

    @Test
    fun `arranca con dos paginas, refs resueltas, cobertura real y programas alrededor de la seleccion`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val snap = s.snapshots.value
        assertEquals(1, channels.prepareCalls)
        assertEquals(2, channels.pageCalls) // página 1 + prefetch de la 2
        assertEquals(60, snap.rowCount)
        assertEquals("1:c0", snap.channelAt(0).id)
        assertEquals(range.earliestStartMs, snap.coverage.startMs)
        assertEquals(range.latestEndMs, snap.coverage.endMs)
        assertEquals(Math.floorDiv(NOW_MS, HOUR) * HOUR, snap.timelineOriginMs)
        // Filas 0..10 (selección en 0) con programas; fila 40 sin cargar todavía.
        assertTrue(snap.programsAt(0).isNotEmpty())
        assertTrue(snap.programsAt(10).isNotEmpty())
        assertTrue(snap.programsAt(40).isEmpty())
        // Orden temporal y bloques: la cobertura cargada rodea el instante (−6 h .. +12 h).
        val row0 = snap.programsAt(0).filterNot { it.isGap }
        assertTrue(row0.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
        assertTrue(row0.first().startMs <= NOW_MS - config.programBehindMs + HOUR)
        assertTrue(row0.last().endMs >= NOW_MS + config.programAheadMs - HOUR)
        // Ninguna ventana pedida depende del viewport: son bloques alineados de 6 h.
        assertTrue(programs.queriedWindows.all { (a, b) -> a % block == 0L && b - a == block })
    }

    @Test
    fun `bajar por las filas pide programas nuevos y paginas nuevas, y las filas son append-only`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val before = s.snapshots.value
        s.onSelectionChanged(25, NOW_MS)
        settle()
        val after = s.snapshots.value
        assertTrue(after.programsAt(30).isNotEmpty())
        assertTrue("una fila ya cargada no se vuelve a pedir", programs.queries < 40)
        assertEquals(before.channelAt(0), after.channelAt(0))
        assertEquals(before.channelAt(59), after.channelAt(59))
        // Selección cerca del final de lo cargado → página 3.
        s.onSelectionChanged(52, NOW_MS)
        settle()
        assertEquals(90, s.snapshots.value.rowCount)
        assertEquals(after.channelAt(59), s.snapshots.value.channelAt(59))
        assertEquals("1:c60", s.snapshots.value.channelAt(60).id)
    }

    @Test
    fun `moverse en el tiempo carga los bloques que faltan sin recargar los que ya estan`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val q1 = programs.queries
        s.onSelectionChanged(0, NOW_MS + 30 * MINUTE)
        settle()
        assertEquals("mismo bloque: sin consultas", q1, programs.queries)
        s.onSelectionChanged(0, NOW_MS + 30 * HOUR)
        settle()
        assertTrue(programs.queries > q1)
        val row = s.snapshots.value.programsAt(0).filterNot { it.isGap }
        assertTrue(row.any { it.range.contains(NOW_MS) })
        assertTrue(row.any { it.range.contains(NOW_MS + 30 * HOUR) })
        assertTrue(row.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
    }

    @Test
    fun `huecos y solapados de la EPG real llegan a la fila`() = runTest {
        val (channels, refs, programs) = sources(withPrograms = false)
        val ref = refOf("c0")
        programs.set(ref, listOf(
            TvProgram("a", null, NOW_MS - HOUR, NOW_MS),
            TvProgram("b", null, NOW_MS + HOUR, NOW_MS + 2 * HOUR),          // hueco de 1 h antes
            TvProgram("c", null, NOW_MS + 90 * MINUTE, NOW_MS + 3 * HOUR)     // solapa con b
        ))
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val row = s.snapshots.value.programsAt(0)
        val titles = row.filterNot { it.isGap }.map { it.title }
        assertEquals(listOf("a", "b", "c"), titles)
        assertTrue(row.any { it.isGap && it.startMs == NOW_MS && it.endMs == NOW_MS + HOUR })
        val b = row.first { it.title == "b" }
        val c = row.first { it.title == "c" }
        assertTrue(c.startMs < b.endMs)
        // Canal sin EPG: fila vacía (nada que pintar), sin excepción.
        assertTrue(s.snapshots.value.programsAt(1).all { it.isGap })
    }

    @Test
    fun `canal sin ref EPG en absoluto recibe Sin informacion por horas, igual que uno con ref pero sin datos`() = runTest {
        val channels = FakeChannelSource(fakeChannels("c", 5))
        // "c0" no aparece en el mapa de refs: nunca resuelve, nunca se pide nada a la red para él.
        val refs = FakeRefSource(refs = channels.channels.drop(1).associate { it.name to refOf(it.name) })
        val programs = FakeProgramSource(initialVersion = 1L, range = range)
        channels.channels.drop(1).forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY) }
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val row0 = s.snapshots.value.programsAt(0) // "c0": sin ref
        assertTrue("fila sin ref debe rellenarse con huecos, no quedar en blanco", row0.isNotEmpty())
        assertTrue(row0.all { it.isGap })
        // Mismo troceado por hora que cualquier otro hueco largo (EpgRowProgramsBuilder.addGap).
        assertTrue(row0.all { it.endMs - it.startMs <= HOUR })
        val row1 = s.snapshots.value.programsAt(1) // "c1": con ref y con datos reales
        assertTrue(row1.any { !it.isGap })
    }

    @Test
    fun `sin datos EPG la cobertura de reserva permite navegar y la fila queda vacia`() = runTest {
        val (channels, refs, programs) = sources(withPrograms = false)
        programs.range = null
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val snap = s.snapshots.value
        assertEquals(NOW_MS - config.fallbackCoverageBehindMs, snap.coverage.startMs)
        assertEquals(NOW_MS + config.fallbackCoverageAheadMs, snap.coverage.endMs)
        assertEquals(60, snap.rowCount)
    }

    @Test
    fun `una version nueva no vacia la guia, recarga los bloques cercanos y sustituye por filas`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val old = s.snapshots.value
        val oldRow0 = old.programsAt(0)
        // Swap: mismos programas pero títulos nuevos, y la consulta tarda (gate).
        channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY, prefix = "v2-${it.name}") }
        programs.gate = kotlinx.coroutines.CompletableDeferred()
        programs.version.value = 2L
        settle(100)
        val during = s.snapshots.value
        assertEquals("origen intacto", old.timelineOriginMs, during.timelineOriginMs)
        assertEquals("filas intactas", old.rowCount, during.rowCount)
        assertEquals("lo pintado se conserva mientras llega lo nuevo", oldRow0, during.programsAt(0))
        programs.gate!!.complete(Unit)
        settle()
        val fresh = s.snapshots.value
        assertEquals(2L, fresh.dataVersion)
        assertTrue(fresh.programsAt(0).filterNot { it.isGap }.all { it.title.startsWith("v2-") })
        assertEquals(old.timelineOriginMs, fresh.timelineOriginMs)
        assertEquals(old.channelAt(5), fresh.channelAt(5))
    }

    @Test
    fun `la seleccion sobrevive a paginas, bloques y versiones nuevas con el mismo instante y canal`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val snap0 = s.snapshots.value
        val geometry = EpgGeometry(snap0.timelineOriginMs, config.timeScale, config.rowHeightPx)
        // 16:00 en punto (no 16:30): ←/→ saltan al programa contiguo, y los de este fixture son de
        // 1 h en punto (FakeProgramSource.hourly) -- para que RIGHT,RIGHT,LEFT,LEFT sea exactamente
        // reversible hace falta arrancar justo en un límite de programa real.
        val controller = EpgNavigationController(config, geometry, snap0, EpgViewport(0, 0, 1_400, 580), madrid(2026, 9, 10, 16, 0), 10)
        controller.onSelectionChanged = { sel -> s.onSelectionChanged(sel.rowIndex, sel.instantMs) }
        val instant = controller.selection.instantMs
        val channelId = snap0.channelAt(10).id

        // ↓ ↓ → → ↑ ↑ ← ←
        listOf(EpgDirection.DOWN, EpgDirection.DOWN, EpgDirection.RIGHT, EpgDirection.RIGHT, EpgDirection.UP, EpgDirection.UP, EpgDirection.LEFT, EpgDirection.LEFT)
            .forEach { controller.move(it); settle(); controller.updateData(s.snapshots.value) }
        assertEquals(10, controller.selection.rowIndex)
        assertEquals(instant, controller.selection.instantMs)
        val scrollX = controller.viewport.scrollXPx

        // Actualización real: versión nueva mientras se navega.
        channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY, prefix = "v2-${it.name}") }
        programs.version.value = 2L
        settle()
        controller.updateData(s.snapshots.value)
        assertEquals(10, controller.selection.rowIndex)
        assertEquals(channelId, s.snapshots.value.channelAt(controller.selection.rowIndex).id)
        assertEquals(instant, controller.selection.instantMs)
        assertEquals("scrollX no se resetea", scrollX, controller.viewport.scrollXPx)
        assertEquals(snap0.timelineOriginMs, controller.geometry.originMs)
        assertNotNull(controller.selectedProgram)
        assertTrue(controller.selectedProgram!!.range.contains(instant))
        assertTrue(controller.selectedProgram!!.title.startsWith("v2-"))

        // ↓ ↑ → ← después del swap: coherente.
        listOf(EpgDirection.DOWN, EpgDirection.UP, EpgDirection.RIGHT, EpgDirection.LEFT).forEach { controller.move(it); settle(); controller.updateData(s.snapshots.value) }
        assertEquals(10, controller.selection.rowIndex)
        assertEquals(instant, controller.selection.instantMs)
        assertEquals(scrollX, controller.viewport.scrollXPx)
    }

    @Test
    fun `si tras la actualizacion el instante cae en un hueco no se selecciona otro programa`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val snap0 = s.snapshots.value
        val geometry = EpgGeometry(snap0.timelineOriginMs, config.timeScale, config.rowHeightPx)
        val controller = EpgNavigationController(config, geometry, snap0, EpgViewport(0, 0, 1_400, 580), NOW_MS + 30 * MINUTE, 0)
        assertNotNull(controller.selectedProgram)
        // El programa desaparece en la versión nueva: hueco de 2 h alrededor del instante.
        val ref = refOf("c0")
        val kept = programs.programs.getValue(ref).filterNot { it.endTime > NOW_MS - HOUR && it.startTime < NOW_MS + HOUR }
        programs.set(ref, kept)
        programs.version.value = 2L
        settle()
        controller.updateData(s.snapshots.value)
        assertEquals(0, controller.selection.rowIndex)
        assertEquals(NOW_MS + 30 * MINUTE, controller.selection.instantMs)
        val selected = controller.selectedProgram
        assertTrue("hueco: sin programa real, sin elegir otro", selected == null || selected.isGap)
        assertNull("OK en un hueco no activa nada", controller.activate())
    }

    @Test
    fun `sesion nueva con otros canales conserva el canal por identidad y el instante`() = runTest {
        val (channels, refs, programs) = sources()
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        val snap0 = s.snapshots.value
        val geometry = EpgGeometry(snap0.timelineOriginMs, config.timeScale, config.rowHeightPx)
        val controller = EpgNavigationController(config, geometry, snap0, EpgViewport(0, 0, 1_400, 580), NOW_MS, 10)
        val instant = controller.selection.instantMs
        // Categoría nueva: c10 pasa a la fila 3; c0 desaparece.
        channels.channels = listOf(channels.channels[20], channels.channels[21], channels.channels[22], channels.channels[10]) + channels.channels.drop(30)
        s.restart("news", NOW_MS + 3 * HOUR)
        settle()
        val snap1 = s.snapshots.value
        assertFalse(snap0.sessionId == snap1.sessionId)
        controller.updateData(snap1)
        assertEquals("mismo canal por identidad", 3, controller.selection.rowIndex)
        assertEquals("1:c10", snap1.channelAt(controller.selection.rowIndex).id)
        assertEquals("el instante no cambia por una actualización", instant, controller.selection.instantMs)
        assertEquals(snap1.timelineOriginMs, controller.geometry.originMs)
        assertTrue(controller.geometry.timeRangeOf(controller.viewport).contains(instant))
        // Canal inexistente en la sesión nueva: índice acotado, instante intacto.
        val c2 = EpgNavigationController(config, geometry, snap0, EpgViewport(0, 0, 1_400, 580), NOW_MS, 0) // fila 0 = c0
        c2.updateData(snap1)
        assertEquals(0, c2.selection.rowIndex)
        assertEquals(NOW_MS, c2.selection.instantMs)
    }

    @Test
    fun `un fallo de consulta no rompe la sesion y se reintenta al navegar`() = runTest {
        val (channels, refs, programs) = sources()
        programs.failNext = true
        val s = session(channels, refs, programs)
        s.start("all", NOW_MS)
        settle()
        assertEquals(60, s.snapshots.value.rowCount)
        assertTrue(log.any { it.startsWith("blockFailed") })
        s.onSelectionChanged(1, NOW_MS)
        settle()
        assertTrue(s.snapshots.value.programsAt(0).isNotEmpty())
    }
}

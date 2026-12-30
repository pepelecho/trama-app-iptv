package com.trama.trama.ui.androidtv.epg

import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.DAY
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.data.FakeChannelSource
import com.trama.trama.ui.androidtv.epg.data.FakeProgramSource
import com.trama.trama.ui.androidtv.epg.data.FakeRefSource
import com.trama.trama.ui.androidtv.epg.data.fakeChannels
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Guía EPG canvas, Fase 4: el ViewModel arranca la sesión una vez, crea el controlador cuando hay
 * viewport y datos, y conserva `(fila, instante)` y scroll aunque la vista se recree.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EpgGuideViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun settle() { dispatcher.scheduler.advanceTimeBy(2_000); dispatcher.scheduler.runCurrent() }

    private fun refOf(name: String) = EpgChannelRef(8L, "epg-$name")

    private var nowMs = NOW_MS

    private fun viewModel(): Triple<EpgGuideViewModel, FakeChannelSource, FakeProgramSource> {
        val channels = FakeChannelSource(fakeChannels("c", 100))
        val refs = FakeRefSource(refs = channels.channels.associate { it.name to refOf(it.name) })
        val programs = FakeProgramSource(range = EpgAvailableRange(NOW_MS - 3 * DAY, NOW_MS + 3 * DAY))
        channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY) }
        val vm = EpgGuideViewModel(EpgGuideConfig(), channels, refs, programs, categoryId = "all", clock = { nowMs }, dispatcher = dispatcher)
        return Triple(vm, channels, programs)
    }

    @Test
    fun `abre una vez, crea el controlador con viewport y datos, y publica estado`() = runTest(dispatcher) {
        val (vm, channels, _) = viewModel()
        vm.open()
        vm.open()
        settle()
        assertEquals("start una sola vez", 1, channels.prepareCalls)
        assertNull("sin viewport no hay controlador", vm.state.value)
        vm.onViewportSize(1_400, 580)
        settle()
        val state = vm.state.value
        assertNotNull(state)
        assertEquals(0, state!!.selection.rowIndex)
        assertEquals(NOW_MS, state.selection.instantMs)
        assertNotNull(vm.selectedProgram)
        assertEquals(60, vm.snapshots.value.rowCount)
    }

    @Test
    fun `mover conserva instante y fila como en el controlador, y OK entrega programa y canal fuente`() = runTest(dispatcher) {
        val (vm, _, _) = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        repeat(10) { vm.move(EpgDirection.DOWN) }
        vm.move(EpgDirection.RIGHT); vm.move(EpgDirection.RIGHT)
        settle()
        assertEquals(10, vm.selection!!.rowIndex)
        // ←/→ saltan al programa siguiente/anterior, no un paso fijo: los programas de este fixture
        // son de 1 h (FakeProgramSource.hourly) y NOW_MS cae justo en un límite de programa, así que
        // 2 RIGHT son 2 h, no 2×30 min.
        assertEquals(NOW_MS + 2 * 60 * 60_000L, vm.selection!!.instantMs)
        var activated: Triple<Int, EpgProgramItem, String?>? = null
        vm.onProgramActivated = { row, program, source -> activated = Triple(row, program, source?.id) }
        val program = vm.activate()
        assertNotNull(program)
        assertEquals(10, activated!!.first)
        assertEquals("1:c10", activated!!.third)
        assertTrue(program!!.range.contains(vm.selection!!.instantMs))
    }

    @Test
    fun `recrear la vista y una version nueva no cambian fila, instante ni scroll`() = runTest(dispatcher) {
        val (vm, channels, programs) = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        repeat(12) { vm.move(EpgDirection.DOWN) }
        repeat(3) { vm.move(EpgDirection.RIGHT) }
        settle()
        val before = vm.state.value!!
        // Guía → reproductor → volver: la vista se recrea y vuelve a informar del mismo tamaño.
        vm.onViewportSize(1_400, 580)
        settle()
        assertEquals(before, vm.state.value)
        // Ingesta con swap mientras tanto.
        channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY, prefix = "v2-${it.name}") }
        programs.version.value = 2L
        settle()
        val after = vm.state.value!!
        assertEquals(before.selection, after.selection)
        assertEquals(before.viewport.scrollXPx, after.viewport.scrollXPx)
        assertTrue(vm.selectedProgram!!.title.startsWith("v2-"))
        // Otro tamaño (p. ej. cambio de layout): mismo instante y fila, viewport re-acotado.
        vm.onViewportSize(1_000, 400)
        settle()
        assertEquals(before.selection, vm.state.value!!.selection)
        assertEquals(1_000, vm.state.value!!.viewport.widthPx)
    }

    // ------------------------------------------------------------------ seguimiento del directo

    @Test
    fun `en directo el reloj mueve el instante en el mismo canal y explorar lo congela`() = runTest(dispatcher) {
        val (vm, _, _) = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        repeat(5) { vm.move(EpgDirection.DOWN) }
        assertTrue("↑/↓ no sacan del directo", vm.isFollowingLive)
        nowMs = NOW_MS + 70 * 60_000L
        vm.followLive()
        assertEquals(5, vm.selection!!.rowIndex)
        assertEquals(nowMs, vm.selection!!.instantMs)
        assertTrue(vm.selectedProgram!!.range.contains(nowMs))
        vm.move(EpgDirection.RIGHT)
        assertFalse("←/→ pasan a exploración", vm.isFollowingLive)
        val explored = vm.state.value
        nowMs += 20 * 60_000L
        vm.followLive()
        assertEquals("explorando no se mueve nada", explored, vm.state.value)
        vm.jumpToNow()
        assertTrue(vm.isFollowingLive)
        assertEquals(5, vm.selection!!.rowIndex)
        assertEquals(nowMs, vm.selection!!.instantMs)
    }

    @Test
    fun `volver tras explorar - menos de 5 min conserva, mas de 5 min vuelve al directo en el mismo canal`() = runTest(dispatcher) {
        val (vm, _, _) = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        repeat(7) { vm.move(EpgDirection.DOWN) }
        repeat(3) { vm.move(EpgDirection.RIGHT) }
        val explored = vm.state.value
        vm.onGuideHidden()
        nowMs += 4 * 60_000L
        vm.onGuideShown()
        assertFalse(vm.isFollowingLive)
        assertEquals(explored, vm.state.value)
        vm.onGuideHidden()
        nowMs += 6 * 60_000L
        vm.onGuideShown()
        assertTrue(vm.isFollowingLive)
        assertEquals(7, vm.selection!!.rowIndex)
        assertEquals(nowMs, vm.selection!!.instantMs)
    }

    @Test
    fun `el proximo avance cae al final del programa seleccionado, con el refresco de tope`() = runTest(dispatcher) {
        val (vm, _, _) = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        val end = vm.selectedProgram!!.endMs
        nowMs = end - 10_000L
        vm.followLive()
        val wait = vm.msUntilNextLiveUpdate()
        assertTrue("justo tras el final: $wait", wait in 10_000L..11_000L)
        nowMs = end - 50 * 60_000L
        vm.followLive()
        assertEquals(EpgGuideConfig().nowTickMs, vm.msUntilNextLiveUpdate())
    }
}

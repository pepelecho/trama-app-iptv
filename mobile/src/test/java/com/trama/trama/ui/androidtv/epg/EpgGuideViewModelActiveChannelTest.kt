package com.trama.trama.ui.androidtv.epg

import com.trama.trama.data.epg.EpgAvailableRange
import com.trama.trama.data.epg.EpgChannelRef
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.DAY
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.data.FakeChannelSource
import com.trama.trama.ui.androidtv.epg.data.FakeProgramSource
import com.trama.trama.ui.androidtv.epg.data.FakeRefSource
import com.trama.trama.ui.androidtv.epg.data.fakeChannels
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * E-01 (errores-pendientes): la guía debe señalar el ÚLTIMO canal reproducido al volver a verse
 * (tras la suspensión, tras el reproductor...), también si antes se estaba explorando con ◄ ►.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EpgGuideViewModelActiveChannelTest {

    private val dispatcher = StandardTestDispatcher()
    private var nowMs = NOW_MS

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        reset()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        reset()
    }

    private fun reset() {
        ActiveChannelState.set(null)
        ActiveChannelState.setGuideCategory(null)
    }

    private fun settle() { dispatcher.scheduler.advanceTimeBy(2_000); dispatcher.scheduler.runCurrent() }

    private fun refOf(name: String) = EpgChannelRef(8L, "epg-$name")

    private fun activeChannel(name: String) = PlayerChannelItem(
        channelId = "1:$name",
        title = name,
        streamUrl = "http://host/live/u/p/$name.ts"
    )

    private fun viewModel(): EpgGuideViewModel {
        val channels = FakeChannelSource(fakeChannels("c", 100))
        val refs = FakeRefSource(refs = channels.channels.associate { it.name to refOf(it.name) })
        val programs = FakeProgramSource(range = EpgAvailableRange(NOW_MS - 3 * DAY, NOW_MS + 3 * DAY))
        channels.channels.forEach { programs.hourly(refOf(it.name), NOW_MS - 2 * DAY, NOW_MS + 3 * DAY) }
        return EpgGuideViewModel(EpgGuideConfig(), channels, refs, programs, categoryId = "all", clock = { nowMs }, dispatcher = dispatcher)
    }

    @Test
    fun `arranque en frio con ultimo canal fuera de la primera pagina abre la guia en ese canal`() = runTest(dispatcher) {
        // Tras la suspensión el proceso es nuevo: el canal activo se siembra desde disco y la guía
        // se abre desde cero. c80 está más allá de la primera página (60 filas).
        ActiveChannelState.set(activeChannel("c80"))
        val vm = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        assertEquals(80, vm.selection!!.rowIndex)
    }

    @Test
    fun `volver a la guia tras zapear en el reproductor recoloca la seleccion en el ultimo canal`() = runTest(dispatcher) {
        ActiveChannelState.set(activeChannel("c5"))
        val vm = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        assertEquals(5, vm.selection!!.rowIndex)

        vm.onGuideHidden() // se abre el reproductor
        ActiveChannelState.set(activeChannel("c20")) // y se zapea hasta c20
        vm.onGuideShown()
        settle()

        assertEquals(20, vm.selection!!.rowIndex)
    }

    @Test
    fun `explorando con flechas, al volver del reproductor la seleccion sigue al ultimo canal y conserva la hora`() = runTest(dispatcher) {
        ActiveChannelState.set(activeChannel("c5"))
        val vm = viewModel()
        vm.open(); vm.onViewportSize(1_400, 580); settle()
        vm.move(EpgDirection.RIGHT) // modo exploración
        assertFalse(vm.isFollowingLive)
        val exploredInstant = vm.selection!!.instantMs

        vm.onGuideHidden()
        ActiveChannelState.set(activeChannel("c20"))
        vm.onGuideShown()
        settle()

        assertEquals("sigue al último canal aunque se estuviera explorando", 20, vm.selection!!.rowIndex)
        assertEquals("la hora explorada se respeta", exploredInstant, vm.selection!!.instantMs)
    }
}

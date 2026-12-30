package com.trama.trama.ui.fragments

import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * E-01 (errores-pendientes), versión MÓVIL: la pantalla «TV» (lista + selector de grupo) debe abrir
 * en el grupo y en el último canal reproducido, también tras la suspensión.
 */
class ActiveChannelListAlignTest {

    @Before
    fun setUp() = reset()

    @After
    fun tearDown() = reset()

    private fun reset() {
        ActiveChannelState.set(null)
        ActiveChannelState.setGuideCategory(null)
    }

    private fun channel(n: Int) = TvChannel(
        id = "1:$n",
        name = "Canal $n",
        logoUrl = "",
        programs = emptyList(),
        streamUrl = "http://host/live/u/p/$n.ts"
    )

    private fun channels(from: Int, count: Int) = (from until from + count).map(::channel)

    private fun active(n: Int) =
        ActiveChannelState.set(PlayerChannelItem(channelId = "1:$n", title = "Canal $n", streamUrl = "http://host/live/u/p/$n.ts"))

    private val ALL = TvGuideConstants.ALL_CHANNELS_ID

    // ------------------------------------------------------------------ grupo

    @Test
    fun `sin canal activo se queda en el grupo actual`() {
        assertEquals("deportes", ActiveChannelListAlign.targetCategory("deportes", listOf(ALL, "deportes")))
    }

    @Test
    fun `con canal activo y grupo guardado va a ese grupo`() {
        active(5)
        ActiveChannelState.setGuideCategory("cine")
        assertEquals("cine", ActiveChannelListAlign.targetCategory(ALL, listOf(ALL, "cine", "deportes")))
    }

    @Test
    fun `con canal activo sin grupo concreto va a Todos los canales`() {
        active(5)
        assertEquals(ALL, ActiveChannelListAlign.targetCategory("deportes", listOf(ALL, "deportes")))
    }

    @Test
    fun `si el grupo guardado ya no existe cae en Todos los canales`() {
        active(5)
        ActiveChannelState.setGuideCategory("borrado")
        assertEquals(ALL, ActiveChannelListAlign.targetCategory("cine", listOf(ALL, "cine")))
    }

    // ------------------------------------------------------------------ posición

    @Test
    fun `indice del canal activo en la lista`() {
        active(7)
        assertEquals(7, ActiveChannelListAlign.indexOfActive(channels(0, 20)))
    }

    @Test
    fun `sin canal activo o ausente no hay indice`() {
        assertEquals(-1, ActiveChannelListAlign.indexOfActive(channels(0, 20)))
        active(99)
        assertEquals(-1, ActiveChannelListAlign.indexOfActive(channels(0, 20)))
    }

    @Test
    fun `canal activo fuera de lo cargado pide mas paginas mientras queden`() {
        active(80)
        assertTrue(ActiveChannelListAlign.shouldLoadMore(channels(0, 30), hasMore = true, extraPagesLoaded = 0))
        assertFalse(ActiveChannelListAlign.shouldLoadMore(channels(0, 30), hasMore = false, extraPagesLoaded = 0))
    }

    @Test
    fun `canal ya cargado no pide mas paginas`() {
        active(10)
        assertFalse(ActiveChannelListAlign.shouldLoadMore(channels(0, 30), hasMore = true, extraPagesLoaded = 0))
    }

    @Test
    fun `sin canal activo no pide paginas`() {
        assertFalse(ActiveChannelListAlign.shouldLoadMore(channels(0, 30), hasMore = true, extraPagesLoaded = 0))
    }

    @Test
    fun `tope de paginas evita cargar sin fin`() {
        active(10_000)
        assertFalse(
            ActiveChannelListAlign.shouldLoadMore(
                channels(0, 30), hasMore = true, extraPagesLoaded = ActiveChannelListAlign.MAX_EXTRA_PAGES
            )
        )
    }
}

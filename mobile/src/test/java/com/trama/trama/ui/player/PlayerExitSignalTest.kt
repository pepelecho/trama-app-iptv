package com.trama.trama.ui.player

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La lista «TV» del móvil solo se recoloca en el último canal al SALIR del reproductor. */
class PlayerExitSignalTest {

    @After
    fun tearDown() {
        PlayerExitSignal.consume()
    }

    @Test
    fun `sin salida de reproductor no hay senal`() {
        assertFalse(PlayerExitSignal.consume())
    }

    @Test
    fun `tras salir del reproductor se consume una sola vez`() {
        PlayerExitSignal.markExited()
        assertTrue(PlayerExitSignal.consume())
        assertFalse(PlayerExitSignal.consume())
    }
}

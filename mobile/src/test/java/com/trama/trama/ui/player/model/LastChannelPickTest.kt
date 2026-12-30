package com.trama.trama.ui.player.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regla común (móvil y TV): un canal bloqueado nunca se muestra como «el último». Se muestra el
 * siguiente sin bloquear, de forma cíclica (tras el último, el primero).
 */
class LastChannelPickTest {

    private fun pick(size: Int, active: Int, blocked: Set<Int>) =
        LastChannelPick.indexOfEffective(size, active) { it in blocked }

    @Test
    fun `canal sin bloquear se queda como esta`() {
        assertEquals(3, pick(10, 3, emptySet()))
        assertEquals(3, pick(10, 3, setOf(4, 5)))
    }

    @Test
    fun `canal bloqueado pasa al siguiente sin bloquear`() {
        assertEquals(4, pick(10, 3, setOf(3)))
        assertEquals(6, pick(10, 3, setOf(3, 4, 5)))
    }

    @Test
    fun `si es el final empieza de nuevo`() {
        assertEquals(0, pick(10, 9, setOf(9)))
        assertEquals(2, pick(10, 8, setOf(8, 9, 0, 1)))
    }

    @Test
    fun `todos bloqueados no marca ninguno`() {
        assertEquals(-1, pick(3, 1, setOf(0, 1, 2)))
    }

    @Test
    fun `sin canal activo o lista vacia no hay indice`() {
        assertEquals(-1, pick(10, -1, emptySet()))
        assertEquals(-1, pick(0, 0, emptySet()))
    }
}

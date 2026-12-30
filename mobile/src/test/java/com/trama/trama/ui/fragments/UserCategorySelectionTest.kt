package com.trama.trama.ui.fragments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E-01 (móvil): el Spinner puede redisparar onItemSelected con el grupo que la alineación acaba de
 * seleccionar. Eso no es una elección del usuario: no debe apagar la alineación ni recargar la lista.
 */
class UserCategorySelectionTest {

    @Test
    fun `reelegir el grupo ya seleccionado es redundante`() {
        assertTrue(ActiveChannelListAlign.isRedundantSelection(current = "cine", requested = "cine"))
    }

    @Test
    fun `elegir otro grupo no es redundante`() {
        assertFalse(ActiveChannelListAlign.isRedundantSelection(current = "cine", requested = "deportes"))
    }
}

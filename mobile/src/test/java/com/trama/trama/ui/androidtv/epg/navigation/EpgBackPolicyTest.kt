package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.navigation.EpgBackPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Política de ATRÁS de la guía (solución B, 2026-12-05): ATRÁS nunca cambia de categoría. Desde los
 * programas: en exploración vuelve al directo; en directo sube el foco a la botonera (en la categoría
 * activa). Desde la botonera no hace nada propio: lo gestiona el menú de la app.
 */
class EpgBackPolicyTest {

    @Test
    fun `popup de descripcion abierto lo cierra antes que nada`() {
        assertEquals(Action.DISMISS_POPUP, EpgBackPolicy.decide(popupOpen = true, focusInCanvas = true, followingLive = false))
        assertEquals(Action.DISMISS_POPUP, EpgBackPolicy.decide(popupOpen = true, focusInCanvas = false, followingLive = true))
    }

    @Test
    fun `en los programas en modo exploracion vuelve al directo`() {
        assertEquals(Action.JUMP_TO_NOW, EpgBackPolicy.decide(popupOpen = false, focusInCanvas = true, followingLive = false))
    }

    @Test
    fun `en los programas en directo sube el foco a la botonera`() {
        assertEquals(Action.FOCUS_CATEGORIES, EpgBackPolicy.decide(popupOpen = false, focusInCanvas = true, followingLive = true))
    }

    @Test
    fun `con el foco en la botonera la guia no gestiona ATRAS y abre el menu`() {
        assertEquals(Action.LET_MENU, EpgBackPolicy.decide(popupOpen = false, focusInCanvas = false, followingLive = true))
        assertEquals(Action.LET_MENU, EpgBackPolicy.decide(popupOpen = false, focusInCanvas = false, followingLive = false))
    }

    @Test
    fun `solo consume ATRAS cuando hay algo que deshacer`() {
        assertEquals(true, EpgBackPolicy.consumes(Action.DISMISS_POPUP))
        assertEquals(true, EpgBackPolicy.consumes(Action.JUMP_TO_NOW))
        assertEquals(true, EpgBackPolicy.consumes(Action.FOCUS_CATEGORIES))
        assertEquals(false, EpgBackPolicy.consumes(Action.LET_MENU))
    }

    @Test
    fun `indice de la categoria a enfocar es la activa y 0 si no existe`() {
        assertEquals(3, EpgBackPolicy.categoryIndexToFocus(listOf("all", "a", "b", "c", "d"), activeId = "c"))
        assertEquals(0, EpgBackPolicy.categoryIndexToFocus(listOf("all", "a"), activeId = "borrada"))
        assertEquals(0, EpgBackPolicy.categoryIndexToFocus(emptyList(), activeId = "all"))
    }
}

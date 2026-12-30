package com.trama.trama.ui.androidtv.epg.navigation

/**
 * Política de ATRÁS de la guía, sin dependencias de Android para poder probarla.
 *
 * Solución B (2026-12-05): ATRÁS nunca cambia de categoría ni "vuelve a Todos los canales". Desde los
 * programas, en exploración vuelve al directo y, en directo, sube el foco a la botonera sobre la
 * categoría ACTIVA; con el foco en la botonera la guía no consume ATRÁS y el menú de la app se abre.
 */
object EpgBackPolicy {

    enum class Action { DISMISS_POPUP, JUMP_TO_NOW, FOCUS_CATEGORIES, LET_MENU }

    fun decide(popupOpen: Boolean, focusInCanvas: Boolean, followingLive: Boolean): Action = when {
        popupOpen -> Action.DISMISS_POPUP
        focusInCanvas && !followingLive -> Action.JUMP_TO_NOW
        focusInCanvas -> Action.FOCUS_CATEGORIES
        else -> Action.LET_MENU
    }

    fun consumes(action: Action): Boolean = action != Action.LET_MENU

    /** Posición de la botonera a enfocar: la de la categoría activa, o 0 si ya no existe. */
    fun categoryIndexToFocus(categoryIds: List<String>, activeId: String): Int =
        categoryIds.indexOf(activeId).coerceAtLeast(0)
}

package com.trama.trama.ui.navigation

import java.util.ArrayDeque

/**
 * Historial de destinos del menú principal. Los fragments anidados (p. ej. ajustes)
 * gestionan su propia pila antes de delegar aquí.
 */
class MainNavigationHistory(
    val rootDestination: MenuDestination = MenuDestination.HOME
) {
    private val stack = ArrayDeque<MenuDestination>()

    var currentDestination: MenuDestination = rootDestination
        private set

    fun navigateTo(destination: MenuDestination, recordHistory: Boolean = true) {
        if (recordHistory && destination != currentDestination) {
            stack.addLast(currentDestination)
        }
        currentDestination = destination
    }

    fun canPop(): Boolean = stack.isNotEmpty()

    fun pop(): MenuDestination? {
        if (stack.isEmpty()) return null
        currentDestination = stack.removeLast()
        return currentDestination
    }

    fun isAtRoot(): Boolean = !canPop() && currentDestination == rootDestination
}

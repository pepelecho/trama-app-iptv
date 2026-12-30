package com.trama.trama.ui.androidtv.navigation

import java.util.ArrayDeque

/**
 * Historial de secciones visitadas en el menú superior de Android TV. Análogo a
 * [com.trama.trama.ui.navigation.MainNavigationHistory] (móvil), tipado a [TvMenuDestination].
 */
class TvNavigationHistory(
    val rootDestination: TvMenuDestination = TvMenuDestination.HOME
) {
    private val stack = ArrayDeque<TvMenuDestination>()

    var currentDestination: TvMenuDestination = rootDestination
        private set

    fun navigateTo(destination: TvMenuDestination, recordHistory: Boolean = true) {
        if (recordHistory && destination != currentDestination) {
            stack.addLast(currentDestination)
        }
        currentDestination = destination
    }

    fun canPop(): Boolean = stack.isNotEmpty()

    fun pop(): TvMenuDestination? {
        if (stack.isEmpty()) return null
        currentDestination = stack.removeLast()
        return currentDestination
    }

    fun isAtRoot(): Boolean = !canPop() && currentDestination == rootDestination
}

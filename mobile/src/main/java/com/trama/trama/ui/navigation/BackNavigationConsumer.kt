package com.trama.trama.ui.navigation

/**
 * Fragmentos de contenido principal que gestionan su propia pila interna
 * antes de delegar la navegación atrás a [com.trama.trama.MainActivity].
 */
interface BackNavigationConsumer {
    fun canHandleBack(): Boolean
    fun handleBack(): Boolean
}

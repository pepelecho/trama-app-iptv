package com.trama.trama.ui.player

/**
 * «Se acaba de salir del reproductor en directo»: la lista «TV» del móvil solo se recoloca en el
 * último canal reproducido en ese caso (no al abrir la app, ni tras suspenderla). Vive en memoria:
 * un arranque nuevo del proceso nunca la tiene activa.
 */
object PlayerExitSignal {
    @Volatile
    private var exited = false

    fun markExited() {
        exited = true
    }

    /** true una sola vez tras [markExited]. */
    fun consume(): Boolean {
        val was = exited
        exited = false
        return was
    }
}

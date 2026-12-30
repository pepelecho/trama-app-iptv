package com.trama.trama.ui.player.model

/**
 * Qué canal se muestra como «el último reproducido» en una lista cuando el real está bloqueado por
 * control parental: nunca el bloqueado, sino el siguiente sin bloquear, de forma cíclica (tras el
 * último, el primero). Es la misma regla que aplica [com.trama.trama.ui.launch.LastChannelLauncher]
 * al arrancar, para las guías (móvil y TV).
 */
object LastChannelPick {

    /**
     * [activeIndex] es la posición del canal activo en una lista de [size] canales (-1 si no está).
     * Devuelve la posición a mostrar, o -1 si no hay ninguna (sin activo, o todos bloqueados).
     */
    fun indexOfEffective(size: Int, activeIndex: Int, isBlocked: (Int) -> Boolean): Int {
        if (size <= 0 || activeIndex !in 0 until size) return -1
        if (!isBlocked(activeIndex)) return activeIndex
        for (offset in 1 until size) {
            val candidate = (activeIndex + offset) % size
            if (!isBlocked(candidate)) return candidate
        }
        return -1
    }
}

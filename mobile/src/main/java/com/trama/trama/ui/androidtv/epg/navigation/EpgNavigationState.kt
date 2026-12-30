package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.model.EpgViewport

/**
 * Guía EPG canvas, Fase 2: la selección lógica es `(fila, instante)`. NO es un programa, ni un
 * índice de programa, ni una posición en pantalla: es un canal y un instante del eje temporal. El
 * programa seleccionado se DERIVA de ella (`EpgNavigator.programAt`), y si en ese instante la fila
 * no tiene programa, la selección sigue siendo válida (hueco).
 */
data class EpgSelection(val rowIndex: Int, val instantMs: Long)

/**
 * Estado completo de navegación: selección + viewport (scroll horizontal y vertical, en píxeles
 * absolutos de la geometría). Inmutable; cada movimiento produce un estado nuevo. El Canvas lo
 * PINTA, no lo posee.
 */
data class EpgNavigationState(val selection: EpgSelection, val viewport: EpgViewport)

/** Resultado de un movimiento: el estado nuevo y si el movimiento chocó con un límite. */
data class EpgMove(val state: EpgNavigationState, val blocked: Boolean) {
    val changed: Boolean get() = !blocked
}

enum class EpgDirection { UP, DOWN, LEFT, RIGHT }

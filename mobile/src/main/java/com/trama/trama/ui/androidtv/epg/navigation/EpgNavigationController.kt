package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgViewport

/**
 * Guía EPG canvas, Fase 2/3: ÚNICO propietario del estado de navegación. Kotlin puro (sin Android):
 * recibe direcciones y OK, aplica [EpgNavigator] y avisa a un observador (el renderer) del estado
 * nuevo. El Canvas no lo modifica nunca.
 *
 * Fase 3: [updateData] recibe instantáneas nuevas de la sesión. La selección `(fila, instante)` se
 * conserva según [EpgSelectionPolicy]; el viewport solo se re-acota (nunca se resetea) y, si el
 * origen temporal de los datos cambia (sesión nueva), se reexpresa para seguir mostrando el mismo
 * instante.
 *
 * OK/Enter: resuelve el programa de `(fila, instante)` y lo entrega a [onProgramActivated]. En un
 * hueco no se inventa ningún programa: el estado no cambia y no se emite nada.
 */
class EpgNavigationController(
    private val config: EpgGuideConfig,
    geometry: EpgGeometry,
    data: EpgGuideData,
    viewport: EpgViewport,
    initialInstantMs: Long,
    initialRowIndex: Int = 0
) {
    var geometry: EpgGeometry = geometry
        private set
    var data: EpgGuideData = data
        private set
    private var navigator = EpgNavigator(config, geometry, data)

    var state: EpgNavigationState = navigator.initialState(viewport, initialInstantMs, initialRowIndex)
        private set

    /** Observador del estado (el renderer). Se invoca solo cuando el estado cambia. */
    var onStateChanged: ((EpgNavigationState) -> Unit)? = null

    /** Observador de la selección (la sesión de datos pide programas alrededor de ella). */
    var onSelectionChanged: ((EpgSelection) -> Unit)? = null

    /** Hook para la fase de reproducción: programa activado con OK. */
    var onProgramActivated: ((rowIndex: Int, program: EpgProgramItem) -> Unit)? = null

    val selection: EpgSelection get() = state.selection
    val viewport: EpgViewport get() = state.viewport

    /** Programa bajo la selección (derivado, nunca almacenado). */
    val selectedProgram: EpgProgramItem? get() = navigator.programAt(state.selection)

    /** [nowMs]: si se pasa, ↑/↓ refresca el instante al reloj real cuando la selección sigue en
     *  directo de verdad (ver [EpgNavigator.moveVertical]); ←/→ lo ignora. */
    fun move(direction: EpgDirection, steps: Int = 1, nowMs: Long? = null): EpgMove {
        val move = navigator.move(state, direction, steps, nowMs)
        publish(move.state)
        return move
    }

    fun jumpToInstant(instantMs: Long) {
        publish(navigator.jumpToInstant(state, instantMs))
    }

    /** Seguimiento del directo (ver [EpgNavigator.followInstant]): misma fila, instante = reloj. */
    fun followInstant(instantMs: Long, realignAfterMs: Long) {
        publish(navigator.followInstant(state, instantMs, realignAfterMs))
    }

    /** OK/Enter. Devuelve el programa activado, o null si la selección está en un hueco. */
    fun activate(): EpgProgramItem? {
        val program = navigator.programAt(state.selection)?.takeUnless { it.isGap } ?: return null
        onProgramActivated?.invoke(state.selection.rowIndex, program)
        return program
    }

    /** El área de programas cambió de tamaño: mismo instante y misma fila, viewport re-acotado. */
    fun onViewportSizeChanged(widthPx: Int, heightPx: Int) {
        val resized = state.viewport.copy(widthPx = widthPx.coerceAtLeast(1), heightPx = heightPx.coerceAtLeast(1))
        publish(state.copy(viewport = reveal(resized, state.selection)))
    }

    /**
     * Datos nuevos (página, bloque de programas, versión EPG, cobertura o sesión nueva). Conserva
     * `(fila, instante)` según la política; el viewport se mantiene salvo re-acotado, y si cambia el
     * origen temporal se reexpresa al mismo instante. Nunca selecciona otro programa por su cuenta.
     */
    fun updateData(next: EpgGuideData) {
        val previous = data
        val previousGeometry = geometry
        data = next
        if (next.timelineOriginMs != previousGeometry.originMs) {
            geometry = previousGeometry.withOrigin(next.timelineOriginMs)
        }
        navigator = EpgNavigator(config, geometry, next)
        val remapped = EpgSelectionPolicy.remap(state.selection, previous, next)
        val instant = navigator.clampInstant(remapped.instantMs)
        val selection = remapped.copy(instantMs = instant)
        var viewport = state.viewport
        if (geometry !== previousGeometry) viewport = previousGeometry.rebaseViewport(viewport, geometry)
        viewport = reveal(navigator.clampViewport(viewport), selection)
        publish(EpgNavigationState(selection, viewport), notifySelection = selection != state.selection)
    }

    private fun reveal(viewport: EpgViewport, selection: EpgSelection): EpgViewport =
        navigator.revealRow(navigator.revealInstant(viewport, selection.instantMs), selection.rowIndex)

    private fun publish(next: EpgNavigationState, notifySelection: Boolean = true) {
        if (next == state) return
        val selectionChanged = next.selection != state.selection
        state = next
        onStateChanged?.invoke(next)
        if (selectionChanged && notifySelection) onSelectionChanged?.invoke(next.selection)
    }
}

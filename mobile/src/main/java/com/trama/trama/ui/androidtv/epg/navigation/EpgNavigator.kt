package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import com.trama.trama.ui.androidtv.epg.model.EpgViewport

/**
 * Guía EPG canvas, Fase 2: navegación D-pad PURA (sin Android, sin estado mutable). Cada función
 * recibe un [EpgNavigationState] y devuelve otro. Reglas, en orden de importancia:
 *
 *  - ↑/↓ cambian SOLO `rowIndex`. El instante se conserva exactamente; `scrollXPx` y el origen
 *    temporal no se tocan (el instante ya era visible, así que sigue siéndolo). El scroll vertical
 *    se mueve lo mínimo para que la fila quede dentro del área.
 *  - ←/→ cambian SOLO el instante, saltando al inicio del programa siguiente/anterior de la fila
 *    (adaptado a su duración: un programa de 4 min se selecciona en una pulsación, uno de 3 h
 *    también). Sin programa siguiente/anterior cargado, cae a [EpgGuideConfig.horizontalStepMs].
 *    La fila y `scrollYPx` no se tocan. El scroll horizontal se mueve lo mínimo para que el
 *    instante quede visible con un margen ([EpgGuideConfig.selectionEdgeMarginMs]).
 *  - El viewport nunca "decide": solo se desplaza lo justo, de forma determinista, y nunca modifica
 *    el instante ni la fila seleccionados.
 *  - Límites: ↑ en la primera fila, ↓ en la última, ← en el inicio de la cobertura y → en su final
 *    devuelven el MISMO estado con `blocked = true`. Sin excepciones, sin saltos, sin envolver.
 */
class EpgNavigator(
    private val config: EpgGuideConfig,
    private val geometry: EpgGeometry,
    private val data: EpgGuideData
) {

    // ------------------------------------------------------------------ movimientos

    fun move(state: EpgNavigationState, direction: EpgDirection, steps: Int = 1, nowMs: Long? = null): EpgMove = when (direction) {
        EpgDirection.UP -> moveVertical(state, -steps, nowMs)
        EpgDirection.DOWN -> moveVertical(state, +steps, nowMs)
        EpgDirection.LEFT -> moveHorizontal(state, -steps)
        EpgDirection.RIGHT -> moveHorizontal(state, +steps)
    }

    /**
     * ↑/↓: solo `rowIndex`; instante intacto; scroll horizontal intacto -- SALVO que la selección
     * siga realmente "en directo" cuando se pasa [nowMs]: si el programa bajo `instantMs` sigue en
     * emisión en este momento (no se navegó explícitamente a otro instante con ←/→, y no es un
     * hueco), el instante se refresca al reloj real ANTES de cambiar de fila, para poder recorrer
     * con ↕ lo que está en emisión de verdad en cada canal. `scrollXPx` no se toca en ningún caso
     * (el desplazamiento de "ahora" en pantalla en el rato que dura esto es insignificante). Sin
     * [nowMs] (por defecto) el comportamiento es exactamente el de antes.
     */
    fun moveVertical(state: EpgNavigationState, rows: Int, nowMs: Long? = null): EpgMove {
        if (data.rowCount == 0) return EpgMove(state, blocked = true)
        val current = state.selection.rowIndex.coerceIn(0, data.rowCount - 1)
        val target = (current + rows).coerceIn(0, data.rowCount - 1)
        if (target == current) return EpgMove(state, blocked = true)
        val instant = followingNowInstant(state.selection, nowMs)
        val selection = EpgSelection(target, instant)
        val viewport = revealRow(state.viewport, target)
        return EpgMove(EpgNavigationState(selection, viewport), blocked = false)
    }

    /** [nowMs] refrescado si la selección actual sigue en directo de verdad; si no, el instante tal cual. */
    private fun followingNowInstant(selection: EpgSelection, nowMs: Long?): Long {
        if (nowMs == null) return selection.instantMs
        val current = programAt(selection) ?: return selection.instantMs
        if (current.isGap || !current.range.contains(nowMs)) return selection.instantMs
        return clampInstant(nowMs)
    }

    /**
     * ←/→: solo el instante; fila intacta; scroll vertical intacto. Salta al inicio del programa
     * SIGUIENTE/ANTERIOR de la fila (no un paso de tiempo fijo): con programas cortos (p. ej. 4 min
     * de infantil) una pulsación selecciona el programa contiguo, no salta varios de golpe; con uno
     * largo, una pulsación también basta. Si la fila no tiene programa siguiente/anterior cargado
     * (huecos sin datos, borde de lo ya pedido) cae a [EpgGuideConfig.horizontalStepMs] como antes,
     * para no quedarse sin poder moverse.
     */
    fun moveHorizontal(state: EpgNavigationState, steps: Int): EpgMove {
        if (data.rowCount == 0) return EpgMove(state, blocked = true)
        val row = state.selection.rowIndex.coerceIn(0, data.rowCount - 1)
        val programs = data.programsAt(row)
        val direction = if (steps >= 0) 1 else -1
        var current = clampInstant(state.selection.instantMs)
        repeat(kotlin.math.abs(steps)) { current = clampInstant(nextProgramBoundary(programs, current, direction)) }
        val target = current
        if (target == clampInstant(state.selection.instantMs)) return EpgMove(state, blocked = true)
        val selection = state.selection.copy(instantMs = target)
        val viewport = revealCell(state.viewport, selection)
        return EpgMove(EpgNavigationState(selection, viewport), blocked = false)
    }

    /**
     * ←/→: lo que importa es que el PROGRAMA seleccionado se vea ENTERO, no solo su inicio. Si ya
     * cabe entero en pantalla no se mueve nada (el cursor simplemente avanza). Si quedaría recortado
     * por cualquier lado -- p. ej. el siguiente a un programa muy largo, que empieza lejos a la
     * derecha --, el scroll lo coloca con su inicio tras el margen izquierdo: así el programa
     * seleccionado queda siempre en el mismo sitio y el siguiente se ve justo a su derecha. Si es
     * más ancho que la pantalla, se enseña desde su inicio. Usa la celda (programa o hueco) bajo
     * la selección.
     */
    fun revealCell(viewport: EpgViewport, selection: EpgSelection): EpgViewport {
        val cell = programAt(selection)?.range ?: gapAt(selection) ?: return revealInstant(viewport, selection.instantMs)
        val x0 = geometry.xFromTime(cell.startMs)
        val x1 = geometry.xFromTime(cell.endMs)
        if (x0 >= viewport.scrollXPx && x1 <= viewport.rightPx) return viewport
        val marginPx = geometry.scale.pxFromDuration(config.selectionEdgeMarginMs)
        return clampViewport(viewport.copy(scrollXPx = x0 - marginPx))
    }

    /** Inicio del programa siguiente ([direction] > 0) o anterior ([direction] < 0) a [current]. */
    private fun nextProgramBoundary(programs: List<EpgProgramItem>, current: Long, direction: Int): Long =
        if (direction > 0) {
            val idx = geometry.firstIndexStartingAtOrAfter(programs, current + 1)
            if (idx < programs.size) programs[idx].startMs else current + config.horizontalStepMs
        } else {
            val idx = geometry.firstIndexStartingAtOrAfter(programs, current) - 1
            if (idx >= 0) programs[idx].startMs else current - config.horizontalStepMs
        }

    /**
     * Selección explícita (p. ej. "ir al directo", "volver a la posición inicial", elegir día):
     * fija el instante y SIEMPRE lo deja justo tras el margen izquierdo, cerca del principio de la
     * pantalla -- no el desplazamiento mínimo de [revealInstant] (que entra por el borde más
     * cercano y depende de dónde estuviera el scroll antes de saltar). La fila no se toca.
     */
    fun jumpToInstant(state: EpgNavigationState, instantMs: Long): EpgNavigationState {
        val target = clampInstant(instantMs)
        return EpgNavigationState(state.selection.copy(instantMs = target), revealInstantAtStart(state.viewport, target))
    }

    /**
     * Seguimiento del directo: el instante pasa a [instantMs] (el reloj) en la MISMA fila. El scroll
     * horizontal NO se mueve en cada avance: solo cuando el instante se ha alejado más de
     * [realignAfterMs] de su sitio tras el margen izquierdo (o ya no cabe), y entonces de una vez a
     * esa posición de partida -- como [jumpToInstant]. Así la pantalla da un único salto cada cierto
     * tiempo en vez de ir arrastrándose.
     */
    fun followInstant(state: EpgNavigationState, instantMs: Long, realignAfterMs: Long): EpgNavigationState {
        val target = clampInstant(instantMs)
        val marginPx = geometry.scale.pxFromDuration(config.selectionEdgeMarginMs)
        val driftPx = geometry.xFromTime(target) - (state.viewport.scrollXPx + marginPx)
        val maxDriftPx = minOf(
            geometry.scale.pxFromDuration(realignAfterMs),
            state.viewport.widthPx - 2 * marginPx
        ).coerceAtLeast(0)
        val viewport = if (driftPx in 0..maxDriftPx) state.viewport else revealInstantAtStart(state.viewport, target)
        return EpgNavigationState(state.selection.copy(instantMs = target), viewport)
    }

    /** Estado inicial: fila 0 (o la indicada) y el instante dado, cerca del principio de la pantalla. */
    fun initialState(viewport: EpgViewport, instantMs: Long, rowIndex: Int = 0): EpgNavigationState {
        val row = if (data.rowCount == 0) 0 else rowIndex.coerceIn(0, data.rowCount - 1)
        val instant = clampInstant(instantMs)
        val vp = revealRow(revealInstantAtStart(clampViewport(viewport), instant), row)
        return EpgNavigationState(EpgSelection(row, instant), vp)
    }

    // ------------------------------------------------------------------ selección → programa

    /** Programa de la fila que contiene el instante, o null si es un hueco. NUNCA "el primero". */
    fun programAt(selection: EpgSelection): EpgProgramItem? {
        if (selection.rowIndex !in 0 until data.rowCount) return null
        return geometry.programAt(data.programsAt(selection.rowIndex), selection.instantMs)
    }

    /**
     * Intervalo que ocupa el hueco en el que cae la selección (entre el programa anterior y el
     * siguiente, acotado a la cobertura), para pintar el cursor cuando no hay programa.
     */
    fun gapAt(selection: EpgSelection): EpgTimeRange? {
        if (selection.rowIndex !in 0 until data.rowCount) return null
        val programs = data.programsAt(selection.rowIndex)
        val t = selection.instantMs
        val nextIndex = geometry.firstIndexStartingAtOrAfter(programs, t + 1)
        var start = data.coverage.startMs
        var i = nextIndex - 1
        while (i >= 0) {
            val p = programs[i]
            if (p.endMs <= t) { start = maxOf(start, p.endMs); break }
            i--
        }
        val end = if (nextIndex < programs.size) programs[nextIndex].startMs else data.coverage.endMs
        return if (end > start) EpgTimeRange(start, end) else null
    }

    // ------------------------------------------------------------------ viewport (mínimo y determinista)

    /** Desplaza solo el eje X, y solo si el instante no está visible con margen. */
    fun revealInstant(viewport: EpgViewport, instantMs: Long): EpgViewport {
        val marginPx = geometry.scale.pxFromDuration(config.selectionEdgeMarginMs)
        val x = geometry.xFromTime(instantMs)
        val left = viewport.scrollXPx
        val right = viewport.rightPx
        val target = when {
            x < left + marginPx -> x - marginPx
            x >= right - marginPx -> x - viewport.widthPx + marginPx + 1
            else -> left
        }
        return clampViewport(viewport.copy(scrollXPx = target))
    }

    /**
     * Como [revealInstant], pero SIEMPRE recoloca (no solo cuando el instante ya no es visible):
     * lo deja justo tras el margen izquierdo, sin importar dónde estuviera el scroll antes. Solo
     * para saltos explícitos ([jumpToInstant], [initialState]) -- ←/→ siguen usando [revealInstant]
     * para no reposicionar la pantalla en cada tecla.
     */
    fun revealInstantAtStart(viewport: EpgViewport, instantMs: Long): EpgViewport {
        val marginPx = geometry.scale.pxFromDuration(config.selectionEdgeMarginMs)
        val target = geometry.xFromTime(instantMs) - marginPx
        return clampViewport(viewport.copy(scrollXPx = target))
    }

    /** Desplaza solo el eje Y, y solo si la fila no está completamente visible. */
    fun revealRow(viewport: EpgViewport, rowIndex: Int): EpgViewport {
        val top = geometry.rowTop(rowIndex)
        val bottom = top + config.rowHeightPx
        val target = when {
            top < viewport.scrollYPx -> top
            bottom > viewport.bottomPx -> bottom - viewport.heightPx
            else -> viewport.scrollYPx
        }
        return clampViewport(viewport.copy(scrollYPx = target))
    }

    /** Scroll acotado a los datos (cobertura temporal y número de filas). */
    fun clampViewport(viewport: EpgViewport): EpgViewport {
        if (data.rowCount == 0) return viewport
        val minX = geometry.xFromTime(data.coverage.startMs)
        val maxX = maxOf(minX, geometry.xFromTime(data.coverage.endMs) - viewport.widthPx)
        val maxY = maxOf(0, geometry.rowTop(data.rowCount) - viewport.heightPx)
        return viewport.copy(scrollXPx = viewport.scrollXPx.coerceIn(minX, maxX), scrollYPx = viewport.scrollYPx.coerceIn(0, maxY))
    }

    /** El instante seleccionable vive en `[cobertura.inicio, cobertura.fin)`. */
    fun clampInstant(instantMs: Long): Long {
        val c = data.coverage
        if (c.endMs <= c.startMs) return c.startMs
        return instantMs.coerceIn(c.startMs, c.endMs - 1)
    }
}

package com.trama.trama.ui.androidtv.epg.geometry

import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgRowSpan
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import com.trama.trama.ui.androidtv.epg.model.EpgTimelineLabel
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.model.EpgXSpan

/**
 * Guía EPG canvas, Fase 0: geometría ABSOLUTA de la guía. Puro Kotlin, sin Android, sin estado
 * mutable.
 *
 * Principio: la posición horizontal de un programa depende SOLO de su instante respecto al origen
 * temporal de la guía y de la escala:
 *
 *     x     = (programStart - originMs) * px/ms
 *     width = (programEnd - programStart) * px/ms
 *
 * Nunca de "el programa anterior", nunca del viewport visible. El viewport es solo una ventana
 * sobre ese plano absoluto: cambiarlo no cambia la geometría, solo qué parte se mira.
 *
 * Vertical: fila `i` ocupa `[i * rowHeight, (i + 1) * rowHeight)`, independiente del tiempo.
 */
class EpgGeometry(
    /** Instante del píxel absoluto 0. Puede desplazarse con [withOrigin] sin alterar posiciones relativas. */
    val originMs: Long,
    val scale: EpgTimeScale,
    val rowHeightPx: Int
) {
    init {
        require(rowHeightPx > 0) { "rowHeightPx debe ser > 0" }
    }

    // ------------------------------------------------------------------ tiempo ↔ x absoluto

    /** Píxel absoluto de un instante. Monótono: t1 < t2 ⇒ x(t1) <= x(t2). */
    fun xFromTime(timeMs: Long): Int = scale.pxFromDuration(timeMs - originMs)

    /** Instante de un píxel absoluto (inversa de [xFromTime] salvo el redondeo a píxel). */
    fun timeFromX(xPx: Int): Long = originMs + scale.durationFromPx(xPx)

    /** Posición y anchura absolutas de un intervalo. Anchura = solo su duración. */
    fun spanOf(range: EpgTimeRange): EpgXSpan {
        val start = xFromTime(range.startMs)
        val end = xFromTime(range.endMs)
        return EpgXSpan(start, end - start)
    }

    fun spanOf(program: EpgProgramItem): EpgXSpan = spanOf(program.range)

    // ------------------------------------------------------------------ viewport

    /** Intervalo de tiempo que cubre el viewport (por su scroll horizontal y su ancho). */
    fun timeRangeOf(viewport: EpgViewport): EpgTimeRange =
        EpgTimeRange(timeFromX(viewport.scrollXPx), timeFromX(viewport.rightPx))

    /** Posición RELATIVA al borde izquierdo del viewport (lo que se pinta), sin cambiar la anchura. */
    fun spanInViewport(range: EpgTimeRange, viewport: EpgViewport): EpgXSpan {
        val absolute = spanOf(range)
        return EpgXSpan(absolute.xPx - viewport.scrollXPx, absolute.widthPx)
    }

    fun spanInViewport(program: EpgProgramItem, viewport: EpgViewport): EpgXSpan =
        spanInViewport(program.range, viewport)

    /** Viewport cuyo borde izquierdo es exactamente [timeMs]; lo demás no cambia. */
    fun viewportStartingAt(timeMs: Long, viewport: EpgViewport): EpgViewport =
        viewport.copy(scrollXPx = xFromTime(timeMs))

    // ------------------------------------------------------------------ filas

    fun rowTop(index: Int): Int = index * rowHeightPx

    fun rowSpan(index: Int): EpgRowSpan = EpgRowSpan(index, rowTop(index), rowHeightPx)

    /** Índice de la fila que contiene el píxel vertical absoluto [yPx] (puede ser negativo o ≥ rowCount). */
    fun rowIndexAt(yPx: Int): Int = Math.floorDiv(yPx, rowHeightPx)

    /** Filas que solapan el viewport, acotadas a `[0, rowCount)`. Vacío si no hay filas. */
    fun visibleRows(viewport: EpgViewport, rowCount: Int): IntRange {
        if (rowCount <= 0) return IntRange.EMPTY
        val first = rowIndexAt(viewport.scrollYPx).coerceIn(0, rowCount - 1)
        val last = rowIndexAt(viewport.bottomPx - 1).coerceIn(0, rowCount - 1)
        return if (last < first) IntRange.EMPTY else first..last
    }

    // ------------------------------------------------------------------ programas

    /**
     * Programas de una fila (ORDENADOS por inicio) que solapan el intervalo visible. Búsqueda
     * binaria del primer candidato + recorrido hasta el primero que empieza después del fin: coste
     * O(log n + visibles), no O(n) por frame. [maxDurationMs] acota cuánto antes del intervalo
     * puede empezar un programa que aún lo solape (misma idea que el límite inferior indexable
     * de la consulta Room).
     */
    fun visiblePrograms(
        sortedByStart: List<EpgProgramItem>,
        visible: EpgTimeRange,
        maxDurationMs: Long = DEFAULT_MAX_PROGRAM_DURATION_MS
    ): List<EpgProgramItem> {
        if (sortedByStart.isEmpty()) return emptyList()
        val lowerBound = visible.startMs - maxDurationMs
        var index = firstIndexStartingAtOrAfter(sortedByStart, lowerBound)
        val result = ArrayList<EpgProgramItem>()
        while (index < sortedByStart.size) {
            val program = sortedByStart[index]
            if (program.startMs >= visible.endMs) break
            if (program.endMs > visible.startMs) result += program
            index++
        }
        return result
    }

    /**
     * Variante sin asignaciones de [visiblePrograms] para el renderer (Fase 1): misma búsqueda
     * binaria y mismo criterio de solape, entregando cada programa visible a [action] en orden.
     */
    inline fun forEachVisibleProgram(
        sortedByStart: List<EpgProgramItem>,
        visibleStartMs: Long,
        visibleEndMs: Long,
        maxDurationMs: Long = DEFAULT_MAX_PROGRAM_DURATION_MS,
        action: (EpgProgramItem) -> Unit
    ) {
        if (sortedByStart.isEmpty()) return
        var index = firstIndexStartingAtOrAfter(sortedByStart, visibleStartMs - maxDurationMs)
        val size = sortedByStart.size
        while (index < size) {
            val program = sortedByStart[index]
            if (program.startMs >= visibleEndMs) break
            if (program.endMs > visibleStartMs) action(program)
            index++
        }
    }

    /** Índice del primer programa con `startMs >= timeMs` (o `size` si ninguno). Lista ordenada por inicio. */
    fun firstIndexStartingAtOrAfter(sortedByStart: List<EpgProgramItem>, timeMs: Long): Int {
        var low = 0
        var high = sortedByStart.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sortedByStart[mid].startMs < timeMs) low = mid + 1 else high = mid
        }
        return low
    }

    /** Programa que contiene el instante (semiabierto), o null si cae en un hueco. */
    fun programAt(sortedByStart: List<EpgProgramItem>, timeMs: Long): EpgProgramItem? {
        val index = firstIndexStartingAtOrAfter(sortedByStart, timeMs + 1) - 1
        if (index < 0) return null
        // Puede haber solapados: el último que empieza a la vez o antes es el candidato natural,
        // pero si acabó antes del instante, mirar los anteriores que aún lo cubren.
        var i = index
        while (i >= 0) {
            val program = sortedByStart[i]
            if (program.range.contains(timeMs)) return program
            if (timeMs - program.startMs > DEFAULT_MAX_PROGRAM_DURATION_MS) break
            i--
        }
        return null
    }

    // ------------------------------------------------------------------ barra de horas

    /**
     * Etiquetas de la barra de horas para el viewport: tramos de [unitMs] alineados al reloj (múltiplos
     * de la unidad en epoch, es decir, en punto y media en cualquier zona con desfase de horas enteras;
     * la zona la aplica quien formatea el texto). Misma fórmula que las celdas, por construcción.
     */
    fun timelineLabels(viewport: EpgViewport, unitMs: Long, leadUnits: Int = 1): List<EpgTimelineLabel> {
        require(unitMs > 0)
        val visible = timeRangeOf(viewport)
        var t = Math.floorDiv(visible.startMs, unitMs) * unitMs - leadUnits * unitMs
        val result = ArrayList<EpgTimelineLabel>()
        while (t < visible.endMs) {
            val span = spanOf(EpgTimeRange(t, t + unitMs))
            result += EpgTimelineLabel(t, span.xPx, span.widthPx)
            t += unitMs
        }
        return result
    }

    // ------------------------------------------------------------------ origen

    /**
     * Misma geometría con otro origen: todas las x absolutas se desplazan la misma cantidad y las
     * posiciones relativas (anchuras, distancias, posición en el viewport reubicado) no cambian.
     */
    fun withOrigin(newOriginMs: Long): EpgGeometry = EpgGeometry(newOriginMs, scale, rowHeightPx)

    /** Píxeles que hay que sumar a un x absoluto de esta geometría para expresarlo en [other]. */
    fun originShiftPxTo(other: EpgGeometry): Int = other.xFromTime(originMs)

    /** Viewport equivalente (misma ventana de tiempo) expresado en la geometría [other]. */
    fun rebaseViewport(viewport: EpgViewport, other: EpgGeometry): EpgViewport =
        viewport.copy(scrollXPx = viewport.scrollXPx + originShiftPxTo(other))

    companion object {
        /**
         * Cota de duración de programa: solo acota búsquedas, nunca excluye datos válidos. MISMO valor
         * que el límite inferior indexable de la consulta por ventana de la capa de datos
         * (`EpgRoomEngine.MAX_PROGRAM_DURATION_MS`, 48 h): lo que Room puede devolver, la geometría
         * lo encuentra.
         */
        const val DEFAULT_MAX_PROGRAM_DURATION_MS: Long = 48L * 60 * 60 * 1000
    }
}

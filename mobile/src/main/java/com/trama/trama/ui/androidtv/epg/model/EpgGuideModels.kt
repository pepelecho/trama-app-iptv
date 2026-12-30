package com.trama.trama.ui.androidtv.epg.model

/**
 * Guía EPG canvas, Fase 0: estructuras de datos MÍNIMAS de la guía. Solo datos, sin Android y
 * sin lógica de carga: la conversión desde `TvProgram`/`AnalyzedItem` se hará en la capa de
 * sesión (Fase 3).
 */

/** Intervalo de tiempo semiabierto `[startMs, endMs)` en ms epoch. */
data class EpgTimeRange(val startMs: Long, val endMs: Long) {
    init {
        require(endMs >= startMs) { "endMs ($endMs) < startMs ($startMs)" }
    }

    val durationMs: Long get() = endMs - startMs
    fun contains(timeMs: Long): Boolean = timeMs >= startMs && timeMs < endMs
    fun overlaps(other: EpgTimeRange): Boolean = startMs < other.endMs && other.startMs < endMs
    fun overlaps(startMs: Long, endMs: Long): Boolean = this.startMs < endMs && startMs < this.endMs
}

/** Un canal = una fila. [index] es su posición vertical en la sesión (0 = primera fila). */
data class EpgChannelItem(
    val id: String,
    val name: String,
    val logoUrl: String?,
    val index: Int
)

/** Un programa (o hueco) de un canal. La posición horizontal se deriva SOLO de [range]. */
data class EpgProgramItem(
    val id: Long,
    val channelId: String,
    val range: EpgTimeRange,
    val title: String,
    val isGap: Boolean = false,
    /** Descripción del programa (EPG). Solo se PINTA fuera de la celda (panel del programa seleccionado). */
    val description: String? = null
) {
    val startMs: Long get() = range.startMs
    val endMs: Long get() = range.endMs
}

/** Posición horizontal y anchura de algo en píxeles. Nunca se calcula "a partir del anterior". */
data class EpgXSpan(val xPx: Int, val widthPx: Int) {
    val endPx: Int get() = xPx + widthPx
    fun overlapsPx(fromPx: Int, toPx: Int): Boolean = xPx < toPx && fromPx < endPx
}

/** Posición vertical y alto de una fila en píxeles. */
data class EpgRowSpan(val index: Int, val topPx: Int, val heightPx: Int) {
    val bottomPx: Int get() = topPx + heightPx
}

/**
 * Viewport del área de programas (sin la columna de canal), en píxeles ABSOLUTOS respecto al
 * origen de la línea de tiempo. Horizontal y vertical son dos números independientes: mover uno
 * nunca toca el otro.
 */
data class EpgViewport(
    /** Píxel absoluto (respecto al origen temporal) del borde izquierdo del área de programas. */
    val scrollXPx: Int,
    /** Píxel absoluto del borde superior (0 = primera fila). */
    val scrollYPx: Int,
    val widthPx: Int,
    val heightPx: Int
) {
    init {
        require(widthPx > 0) { "widthPx debe ser > 0" }
        require(heightPx > 0) { "heightPx debe ser > 0" }
    }

    val rightPx: Int get() = scrollXPx + widthPx
    val bottomPx: Int get() = scrollYPx + heightPx

    fun scrolledHorizontally(byPx: Int): EpgViewport = copy(scrollXPx = scrollXPx + byPx)
    fun scrolledVertically(byPx: Int): EpgViewport = copy(scrollYPx = scrollYPx + byPx)
}

/** Etiqueta de la barra de horas: instante y su posición absoluta. */
data class EpgTimelineLabel(val timeMs: Long, val xPx: Int, val widthPx: Int)

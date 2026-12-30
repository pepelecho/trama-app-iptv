package com.trama.trama.ui.androidtv.epg.geometry

import java.util.concurrent.TimeUnit

/**
 * Guía EPG canvas, Fase 0: escala temporal continua. Convierte DURACIONES (ms) a píxeles y
 * viceversa a partir de [pixelsPerHour]. Es la única conversión tiempo ↔ píxel de la guía: la
 * barra de horas, las celdas, la línea de "ahora" y el scroll la comparten, así que no pueden
 * desalinearse.
 *
 * `px = floor(ms * pixelsPerHour / 1h)`: aritmética entera en Long (sin coma flotante, sin
 * acumulación de error) y `floorDiv` para que los valores negativos (antes del origen) sean
 * monótonos igual que los positivos.
 */
class EpgTimeScale(val pixelsPerHour: Int) {

    init {
        require(pixelsPerHour > 0) { "pixelsPerHour debe ser > 0" }
    }

    /** Píxeles que ocupa una duración. Monótona y sin saltos: nunca varía más de ceil(px/h / 60) por minuto. */
    fun pxFromDuration(durationMs: Long): Int =
        Math.floorDiv(durationMs * pixelsPerHour, HOUR_MS).toInt()

    /** Duración representada por una distancia en píxeles (inversa aproximada de [pxFromDuration]). */
    fun durationFromPx(px: Int): Long =
        Math.floorDiv(px.toLong() * HOUR_MS, pixelsPerHour.toLong())

    /** Escala con otra densidad de píxeles por hora (zoom); el resto de la geometría no cambia. */
    fun withPixelsPerHour(pixelsPerHour: Int): EpgTimeScale = EpgTimeScale(pixelsPerHour)

    override fun equals(other: Any?): Boolean = other is EpgTimeScale && other.pixelsPerHour == pixelsPerHour
    override fun hashCode(): Int = pixelsPerHour
    override fun toString(): String = "EpgTimeScale($pixelsPerHour px/h)"

    companion object {
        val HOUR_MS: Long = TimeUnit.HOURS.toMillis(1)
    }
}

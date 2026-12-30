package com.trama.trama.data.catalog

/**
 * Progreso real para fases de importación de duración desconocida (no sabemos cuántos elementos
 * trae un proveedor Xtream ni cuántas líneas tiene un M3U hasta haberlo leído entero). En vez de
 * fingir un total (el M3U pasaba `total = processed`, lo que
 * dejaba la barra clavada en un porcentaje fijo), esto crece con cada elemento realmente
 * procesado y se satura suavemente hacia `base + span` sin alcanzarlo nunca del todo — la fase
 * que llama es quien decide cuándo saltar al valor final, al terminar de verdad.
 */
object ImportProgress {
    fun saturating(count: Int, base: Int, span: Int, half: Int = 2000): Int {
        if (count <= 0) return base
        val fraction = count.toFloat() / (count + half)
        return base + (span * fraction).toInt()
    }
}

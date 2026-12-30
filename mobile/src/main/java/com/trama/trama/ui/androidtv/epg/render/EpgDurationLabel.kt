package com.trama.trama.ui.androidtv.epg.render

/** Duración corta de un programa ("1h 50m", "1h", "45m"), el mismo formato en el encabezado y en las celdas. */
object EpgDurationLabel {
    fun short(totalMinutes: Int): String {
        val minutes = totalMinutes.coerceAtLeast(0)
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }
}

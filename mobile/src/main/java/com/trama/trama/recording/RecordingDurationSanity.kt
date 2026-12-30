package com.trama.trama.recording

/**
 * Comprobación de coherencia de la duración leída del archivo grabado. Los TS de IPTV a veces traen
 * un salto de reloj (p. ej. +24 h) y ffmpeg devuelve una duración absurda (1444 min para 4 min reales).
 * El reloj de pared (inicio y fin efectivos de la grabación) manda sobre el archivo.
 */
object RecordingDurationSanity {

    private const val MARGIN_MINUTES = 5
    private const val MAX_WITHOUT_REFERENCE_MINUTES = 12 * 60

    /** [fileMinutes] si es creíble frente a [wallClockMinutes]; `null` si hay que descartarla. */
    fun plausibleFileMinutes(fileMinutes: Int, wallClockMinutes: Int?): Int? {
        if (fileMinutes <= 0) return null
        val limit = if (wallClockMinutes != null && wallClockMinutes >= 0) {
            wallClockMinutes * 3 / 2 + MARGIN_MINUTES
        } else {
            MAX_WITHOUT_REFERENCE_MINUTES
        }
        return fileMinutes.takeIf { it <= limit }
    }

    /** Minutos enteros entre dos instantes, o `null` si el fin no es posterior al inicio. */
    fun wallClockMinutes(startMs: Long, endMs: Long): Int? {
        if (endMs < startMs) return null
        return ((endMs - startMs) / 60_000L).toInt()
    }
}

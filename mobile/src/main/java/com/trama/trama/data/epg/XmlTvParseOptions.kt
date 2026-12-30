package com.trama.trama.data.epg

import com.trama.trama.data.local.entities.EpgSourceEntity

/**
 * Recorta la guía al cargarla para no materializar programas fuera de la ventana útil.
 *
 * `minEndTimeMillis` es un recorte de RETENCIÓN histórica (optimización): no tiene sentido
 * materializar aquí un programa que [com.trama.trama.data.epg.EpgRoomMirror] va a purgar en el
 * mismo instante por haber superado `cacheRetentionHours` — la purga real ocurre en Room vía
 * `EpgProgrammeDao.deleteExpired`, esto es solo para no insertarlo y borrarlo acto seguido.
 * `maxStartTimeMillis` NO se deriva de `cacheRetentionHours` (ver [forSource]): la ventana de
 * programación futura es independiente de cuánto pasado se conserva.
 */
data class XmlTvParseOptions(
    val minEndTimeMillis: Long? = null,
    val maxStartTimeMillis: Long? = null,
    val timeShiftMinutes: Int = 0
) {
    val hasTimeWindow: Boolean
        get() = minEndTimeMillis != null || maxStartTimeMillis != null

    fun isWithinWindow(start: Long, end: Long): Boolean {
        if (!hasTimeWindow) return true
        minEndTimeMillis?.let { if (end < it) return false }
        maxStartTimeMillis?.let { if (start > it) return false }
        return true
    }

    companion object {
        private const val MILLIS_PER_HOUR = 3_600_000L

        fun unrestricted(timeShiftMinutes: Int = 0): XmlTvParseOptions =
            XmlTvParseOptions(timeShiftMinutes = timeShiftMinutes)

        fun forSource(
            source: EpgSourceEntity,
            nowMillis: Long = System.currentTimeMillis()
        ): XmlTvParseOptions {
            if (source.cacheRetentionHours <= 0) {
                return unrestricted(source.timeShift)
            }
            val retentionMs = source.cacheRetentionHours * MILLIS_PER_HOUR
            return XmlTvParseOptions(
                minEndTimeMillis = nowMillis - retentionMs,
                // Sin tope de futuro: la retención histórica no debe limitar cuánta
                // programación futura se acepta (ver docstring de la clase).
                maxStartTimeMillis = null,
                timeShiftMinutes = source.timeShift
            )
        }
    }
}

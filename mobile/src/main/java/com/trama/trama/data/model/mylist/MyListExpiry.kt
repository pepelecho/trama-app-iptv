package com.trama.trama.data.model.mylist

/** Hasta cuándo tiene sentido una entrada de programa o recordatorio en "Mi lista". */
object MyListExpiry {

    /** Sin hora de fin fiable (algunos eventos deportivos), se da el programa por terminado pasado esto. */
    private const val DEFAULT_DURATION_MS = 2 * 60 * 60 * 1000L

    /** Fin del programa: su hora de fin, o inicio + [DEFAULT_DURATION_MS] si no la tiene. */
    fun endOf(entry: TvListEntry): Long =
        if (entry.endTime > entry.startTime) entry.endTime else entry.startTime + DEFAULT_DURATION_MS
}

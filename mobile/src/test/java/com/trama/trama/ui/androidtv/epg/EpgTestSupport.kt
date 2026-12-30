package com.trama.trama.ui.androidtv.epg

import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Guía EPG canvas, Fase 0: fechas fijas y fábricas para los tests de geometría. */
object EpgTestSupport {

    val MADRID: ZoneId = ZoneId.of("Europe/Madrid")
    val MINUTE: Long = TimeUnit.MINUTES.toMillis(1)
    val HOUR: Long = TimeUnit.HOURS.toMillis(1)
    val DAY: Long = TimeUnit.DAYS.toMillis(1)

    /** 2026-09-10T12:00:00Z (14:00 en Madrid, CEST). */
    val NOW_MS: Long = Instant.parse("2026-09-10T12:00:00Z").toEpochMilli()

    /** Origen de la línea de tiempo de los tests: medianoche de Madrid del 2026-09-10. */
    val ORIGIN_MS: Long = madrid(2026, 9, 10, 0, 0)

    fun madrid(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(MADRID).toInstant().toEpochMilli()

    private var nextId = 1L

    fun program(startMs: Long, endMs: Long, channelId: String = "c1", title: String = "p@$startMs"): EpgProgramItem =
        EpgProgramItem(id = nextId++, channelId = channelId, range = EpgTimeRange(startMs, endMs), title = title)

    /** Programas consecutivos de una hora desde [fromMs]. */
    fun hourly(fromMs: Long, count: Int, channelId: String = "c1"): List<EpgProgramItem> =
        (0 until count).map { program(fromMs + it * HOUR, fromMs + (it + 1) * HOUR, channelId, "h$it") }
}

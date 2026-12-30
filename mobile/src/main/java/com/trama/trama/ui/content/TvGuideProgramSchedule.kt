package com.trama.trama.ui.content

import android.content.Context
import com.trama.trama.R
import com.trama.trama.ui.content.adapter.TvGuideProgramAdapter
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TvGuideProgramSchedule {

    private val dayLabelFormatter =
        DateTimeFormatter.ofPattern("d 'DE' MMMM", Locale.forLanguageTag("es-ES"))

    /**
     * Vista inicial: ayer, hoy y mañana -- SIEMPRE, sea la hora que sea (incluido el último
     * programa de ayer, aunque empiece antes de las 00:00 de ayer y termine ya entrada la
     * madrugada). El resto -- días anteriores a ayer, o de pasado mañana en adelante -- solo
     * aparece al pulsar "Ver toda la programación" (ver [TvGuideDialogHelper]).
     */
    fun initialVisiblePrograms(
        programs: List<TvProgram>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): List<TvProgram> {
        if (programs.isEmpty()) return emptyList()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val rangeStart = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeEnd = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        return programs
            .filter { program -> program.startTime < rangeEnd && program.endTime > rangeStart }
            .sortedBy { it.startTime }
    }

    fun isShowingFullCache(allPrograms: List<TvProgram>, visiblePrograms: List<TvProgram>): Boolean {
        if (allPrograms.isEmpty()) return true
        if (visiblePrograms.size != allPrograms.size) return false
        val visibleStarts = visiblePrograms.map { it.startTime }.toSet()
        return allPrograms.all { it.startTime in visibleStarts }
    }

    fun hasMoreCachedPrograms(allPrograms: List<TvProgram>, visiblePrograms: List<TvProgram>): Boolean {
        if (allPrograms.isEmpty()) return false
        return !isShowingFullCache(allPrograms, visiblePrograms)
    }

    fun dayKey(startTime: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(startTime).atZone(zone).toLocalDate()
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun formatDayLabel(
        context: Context,
        dayKey: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val day = Instant.ofEpochMilli(dayKey).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val label = when (day) {
            today -> context.getString(R.string.tv_program_day_today)
            today.minusDays(1) -> context.getString(R.string.tv_program_day_yesterday)
            today.plusDays(1) -> context.getString(R.string.tv_program_day_tomorrow)
            else -> day.format(dayLabelFormatter)
        }
        return label.uppercase(Locale.getDefault())
    }

    fun buildListItems(
        context: Context,
        programs: List<TvProgram>,
        now: Long = System.currentTimeMillis()
    ): List<TvGuideProgramAdapter.ListItem> {
        val zone = ZoneId.systemDefault()
        val sorted = programs.sortedBy { it.startTime }
        val items = mutableListOf<TvGuideProgramAdapter.ListItem>()
        var currentDayKey: Long? = null

        sorted.forEach { program ->
            val programDayKey = dayKey(program.startTime, zone)
            if (programDayKey != currentDayKey) {
                currentDayKey = programDayKey
                items += TvGuideProgramAdapter.ListItem.DayHeader(
                    label = formatDayLabel(context, programDayKey, now, zone),
                    dayKey = programDayKey
                )
            }
            val isCurrent = TvProgramSchedule.isCurrentlyAiring(program, now)
            items += TvGuideProgramAdapter.ListItem.Program(
                TvGuideProgramAdapter.ProgramItem(
                    program = program,
                    isCurrent = isCurrent
                )
            )
        }
        return items
    }

    fun indexOfCurrentProgram(items: List<TvGuideProgramAdapter.ListItem>): Int {
        return items.indexOfFirst { item ->
            item is TvGuideProgramAdapter.ListItem.Program && item.data.isCurrent
        }
    }

    /** Posición a la que hacer scroll al abrir o ampliar la guía. */
    fun scrollTargetIndex(
        items: List<TvGuideProgramAdapter.ListItem>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Int {
        indexOfCurrentProgram(items).takeIf { it >= 0 }?.let { return it }

        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayKey = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val yesterdayKey = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        items.indexOfFirst { item ->
            item is TvGuideProgramAdapter.ListItem.Program &&
                dayKey(item.data.program.startTime, zone) == todayKey
        }.takeIf { it >= 0 }?.let { return it }

        return items.indexOfLast { item ->
            item is TvGuideProgramAdapter.ListItem.Program &&
                dayKey(item.data.program.startTime, zone) == yesterdayKey
        }.coerceAtLeast(0)
    }
}

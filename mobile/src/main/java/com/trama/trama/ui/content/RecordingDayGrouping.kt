package com.trama.trama.ui.content

import java.util.Calendar
import java.util.TimeZone

/**
 * Agrupación de grabaciones por día local para el carril de días de Grabaciones TV. Funciones
 * puras: la lista de entrada va ya ordenada de más reciente a más antigua y cada grabación se
 * coloca por su INICIO (una que cruza la medianoche cuenta en el día en que empezó).
 */
object RecordingDayGrouping {

    /** Un día con grabaciones: sus filas son `firstIndex until firstIndex + count`. */
    data class DayGroup(val dayStartMs: Long, val firstIndex: Int, val count: Int)

    enum class RelativeDay { TOMORROW, TODAY, YESTERDAY, DATE }

    /** Medianoche local del día de [epochMs]. */
    fun dayStart(epochMs: Long, zone: TimeZone): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = epochMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    fun groupDescending(startsMs: List<Long>, zone: TimeZone): List<DayGroup> {
        val groups = mutableListOf<DayGroup>()
        startsMs.forEachIndexed { index, start ->
            val day = dayStart(start, zone)
            val last = groups.lastOrNull()
            if (last != null && last.dayStartMs == day) {
                groups[groups.lastIndex] = last.copy(count = last.count + 1)
            } else {
                groups += DayGroup(day, index, 1)
            }
        }
        return groups
    }

    /** Índice del día al que pertenece la fila [row], o -1 si no hay tal fila. */
    fun dayIndexForRow(groups: List<DayGroup>, row: Int): Int =
        groups.indexOfFirst { row >= it.firstIndex && row < it.firstIndex + it.count }

    /** Primera fila del día [dayIndex], o -1 si no existe. */
    fun rowForDay(groups: List<DayGroup>, dayIndex: Int): Int =
        groups.getOrNull(dayIndex)?.firstIndex ?: -1

    /** Filas del día [dayIndex] (vacío si no existe). */
    fun rowsOfDay(groups: List<DayGroup>, dayIndex: Int): IntRange {
        val group = groups.getOrNull(dayIndex) ?: return IntRange.EMPTY
        return group.firstIndex until group.firstIndex + group.count
    }

    fun relativeDay(dayStartMs: Long, nowMs: Long, zone: TimeZone): RelativeDay {
        val today = dayStart(nowMs, zone)
        val cal = Calendar.getInstance(zone).apply { timeInMillis = today }
        cal.add(Calendar.DAY_OF_YEAR, 1)
        val tomorrow = cal.timeInMillis
        cal.timeInMillis = today
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterday = cal.timeInMillis
        return when (dayStartMs) {
            today -> RelativeDay.TODAY
            tomorrow -> RelativeDay.TOMORROW
            yesterday -> RelativeDay.YESTERDAY
            else -> RelativeDay.DATE
        }
    }
}

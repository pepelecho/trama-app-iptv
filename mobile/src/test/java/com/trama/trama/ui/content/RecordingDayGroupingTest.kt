package com.trama.trama.ui.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.Calendar
import java.util.TimeZone
import org.junit.Test

/** Agrupación de grabaciones por día local, para el carril de días de Grabaciones TV. */
class RecordingDayGroupingTest {

    private val zone = TimeZone.getTimeZone("Europe/Madrid")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun `lista vacia no tiene grupos`() {
        assertTrue(RecordingDayGrouping.groupDescending(emptyList(), zone).isEmpty())
    }

    @Test
    fun `un solo dia agrupa todas las filas`() {
        val starts = listOf(at(2026, 12, 4, 21), at(2026, 12, 4, 14), at(2026, 12, 4, 1))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(1, groups.size)
        assertEquals(0, groups[0].firstIndex)
        assertEquals(3, groups[0].count)
        assertEquals(RecordingDayGrouping.dayStart(at(2026, 12, 4, 9), zone), groups[0].dayStartMs)
    }

    @Test
    fun `varios dias en orden descendente`() {
        val starts = listOf(
            at(2026, 12, 4, 21), at(2026, 12, 4, 14),
            at(2026, 12, 3, 22),
            at(2026, 11, 28, 10), at(2026, 11, 28, 9)
        )
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(listOf(0, 2, 3), groups.map { it.firstIndex })
        assertEquals(listOf(2, 1, 2), groups.map { it.count })
    }

    @Test
    fun `medianoche local separa dias`() {
        val starts = listOf(at(2026, 12, 4, 0, 0), at(2026, 12, 3, 23, 59))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(2, groups.size)
    }

    @Test
    fun `la grabacion se coloca por su inicio aunque cruce medianoche`() {
        // Empieza a las 23:50 del 3 y acaba despues de medianoche: cuenta como dia 3.
        val starts = listOf(at(2026, 12, 4, 8), at(2026, 12, 3, 23, 50))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(listOf(1, 1), groups.map { it.count })
    }

    @Test
    fun `dia de una fila enfocada`() {
        val starts = listOf(at(2026, 12, 4, 21), at(2026, 12, 4, 14), at(2026, 12, 3, 22))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(0, RecordingDayGrouping.dayIndexForRow(groups, 0))
        assertEquals(0, RecordingDayGrouping.dayIndexForRow(groups, 1))
        assertEquals(1, RecordingDayGrouping.dayIndexForRow(groups, 2))
        assertEquals(-1, RecordingDayGrouping.dayIndexForRow(groups, 3))
        assertEquals(-1, RecordingDayGrouping.dayIndexForRow(groups, -1))
    }

    @Test
    fun `fila a la que saltar para un dia`() {
        val starts = listOf(at(2026, 12, 4, 21), at(2026, 12, 4, 14), at(2026, 12, 3, 22))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(0, RecordingDayGrouping.rowForDay(groups, 0))
        assertEquals(2, RecordingDayGrouping.rowForDay(groups, 1))
        assertEquals(-1, RecordingDayGrouping.rowForDay(groups, 2))
    }

    @Test
    fun `filas de un dia`() {
        val starts = listOf(at(2026, 12, 4, 21), at(2026, 12, 4, 14), at(2026, 12, 3, 22))
        val groups = RecordingDayGrouping.groupDescending(starts, zone)
        assertEquals(0..1, RecordingDayGrouping.rowsOfDay(groups, 0))
        assertEquals(2..2, RecordingDayGrouping.rowsOfDay(groups, 1))
        assertTrue(RecordingDayGrouping.rowsOfDay(groups, 5).isEmpty())
    }

    @Test
    fun `etiqueta relativa de un dia`() {
        val now = at(2026, 12, 4, 15)
        fun rel(y: Int, m: Int, d: Int) =
            RecordingDayGrouping.relativeDay(RecordingDayGrouping.dayStart(at(y, m, d, 12), zone), now, zone)
        assertEquals(RecordingDayGrouping.RelativeDay.TOMORROW, rel(2026, 12, 5))
        assertEquals(RecordingDayGrouping.RelativeDay.TODAY, rel(2026, 12, 4))
        assertEquals(RecordingDayGrouping.RelativeDay.YESTERDAY, rel(2026, 12, 3))
        assertEquals(RecordingDayGrouping.RelativeDay.DATE, rel(2026, 11, 28))
        assertEquals(RecordingDayGrouping.RelativeDay.DATE, rel(2026, 12, 9))
    }

    @Test
    fun `etiqueta relativa respeta el cambio de ano`() {
        val now = at(2027, 1, 1, 10)
        val yesterday = RecordingDayGrouping.dayStart(at(2026, 12, 31, 20), zone)
        assertEquals(RecordingDayGrouping.RelativeDay.YESTERDAY, RecordingDayGrouping.relativeDay(yesterday, now, zone))
    }
}

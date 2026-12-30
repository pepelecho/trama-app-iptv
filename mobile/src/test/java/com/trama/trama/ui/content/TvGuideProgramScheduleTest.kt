package com.trama.trama.ui.content

import com.trama.trama.ui.content.model.TvProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TvGuideProgramScheduleTest {

    private val zone = ZoneId.of("Europe/Madrid")

    @Test
    fun dayKey_sameForProgramsOnSameDay() {
        val day = LocalDate.of(2026, 6, 30)
        val morning = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val evening = day.atTime(22, 0).atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            TvGuideProgramSchedule.dayKey(morning, zone),
            TvGuideProgramSchedule.dayKey(evening, zone)
        )
    }

    @Test
    fun initialVisiblePrograms_excludesProgramsFarInPast() {
        val today = LocalDate.of(2026, 6, 30)
        val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val old = today.minusDays(10).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val current = today.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()

        val visible = TvGuideProgramSchedule.initialVisiblePrograms(
            listOf(program("Old", old), program("Today", current)),
            now
        )

        assertEquals(1, visible.size)
        assertEquals("Today", visible.single().name)
    }

    @Test
    fun initialVisiblePrograms_includesYesterdayTodayAndTomorrow() {
        val today = LocalDate.of(2026, 6, 30)
        val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val yesterday = today.minusDays(1).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        val tomorrow = today.plusDays(1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dayAfterTomorrow = today.plusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val weekAgo = today.minusDays(7).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val todayProgram = today.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()

        val visible = TvGuideProgramSchedule.initialVisiblePrograms(
            listOf(
                program("WeekAgo", weekAgo),
                program("Ayer", yesterday),
                program("Hoy", todayProgram),
                program("Manana", tomorrow),
                program("PasadoManana", dayAfterTomorrow)
            ),
            now
        )

        assertEquals(3, visible.size)
        assertEquals("Ayer", visible[0].name)
        assertEquals("Hoy", visible[1].name)
        assertEquals("Manana", visible[2].name)
    }

    @Test
    fun initialVisiblePrograms_doesNotFallbackToAllWhenEmpty() {
        val today = LocalDate.of(2026, 6, 30)
        val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val weekAgo = today.minusDays(7).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        val visible = TvGuideProgramSchedule.initialVisiblePrograms(
            listOf(program("Old", weekAgo)),
            now
        )

        assertTrue(visible.isEmpty())
    }

    @Test
    fun hasMoreCachedPrograms_whenFutureOrPastOutsideInitialWindow() {
        val today = LocalDate.of(2026, 6, 30)
        val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val all = listOf(
            program("PasadoManana", today.plusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()),
            program("Today", now)
        )
        val visible = TvGuideProgramSchedule.initialVisiblePrograms(all, now)

        assertTrue(TvGuideProgramSchedule.hasMoreCachedPrograms(all, visible))
    }

    @Test
    fun hasMoreCachedPrograms_falseWhenAllVisible() {
        val today = LocalDate.of(2026, 6, 30)
        val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val all = listOf(program("Today", now))

        assertFalse(TvGuideProgramSchedule.hasMoreCachedPrograms(all, all))
    }

    private fun program(name: String, start: Long): TvProgram {
        return TvProgram(
            name = name,
            description = null,
            startTime = start,
            endTime = start + 3_600_000L
        )
    }
}

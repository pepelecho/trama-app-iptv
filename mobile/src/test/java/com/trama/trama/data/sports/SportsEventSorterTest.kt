package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsEventRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsEventSorterTest {

    private fun event(id: Int, sport: String, start: String, league: String = "") =
        SportsEventRecord(id, "e$id", league, sport, "", start, start, "Europe/Madrid")

    private fun order(vararg events: SportsEventRecord) =
        SportsEventSorter.sortBySportPriority(events.toList(), mapOf("Fútbol" to 1, "Tenis" to 2)).map { it.id }

    @Test
    fun `dentro del mismo deporte y dia manda la prioridad de los segundos sobre la hora`() {
        assertEquals(
            listOf(3, 2, 1),
            order(
                event(1, "Fútbol", "2026-12-30 12:00:03"),
                event(2, "Fútbol", "2026-12-30 16:00:02"),
                event(3, "Fútbol", "2026-12-30 21:00:00")
            )
        )
    }

    @Test
    fun `la liga con un partido en television sale primero y entera`() {
        assertEquals(
            listOf(1, 2, 3, 4, 5),
            order(
                event(4, "Fútbol", "2026-12-30 17:50:00", "Liga Endesa"),
                event(2, "Fútbol", "2026-12-30 01:00:01", "NBA"),
                event(5, "Fútbol", "2026-12-30 00:00:02", "Liga U"),
                event(1, "Fútbol", "2026-12-30 04:30:00", "NBA"),
                event(3, "Fútbol", "2026-12-30 02:00:01", "NBA")
            )
        )
    }

    @Test
    fun `una liga de primer nivel sin television va entera delante de las demas`() {
        assertEquals(
            listOf(1, 2, 3),
            order(
                event(3, "Fútbol", "2026-12-30 10:00:02", "Championship"),
                event(2, "Fútbol", "2026-12-30 21:00:01", "Serie A"),
                event(1, "Fútbol", "2026-12-30 18:00:01", "Serie A")
            )
        )
    }

    @Test
    fun `el dia va antes que la prioridad`() {
        assertEquals(
            listOf(1, 2),
            order(event(2, "Fútbol", "2026-12-31 12:00:00"), event(1, "Fútbol", "2026-12-30 21:00:03"))
        )
    }

    @Test
    fun `con la misma prioridad va por hora`() {
        assertEquals(
            listOf(1, 2),
            order(event(2, "Fútbol", "2026-12-30 18:00:01"), event(1, "Fútbol", "2026-12-30 16:00:01"))
        )
    }

    @Test
    fun `el orden de deportes del usuario sigue por delante`() {
        assertEquals(
            listOf(1, 2),
            order(event(2, "Tenis", "2026-12-30 10:00:00"), event(1, "Fútbol", "2026-12-31 22:00:03"))
        )
    }
}

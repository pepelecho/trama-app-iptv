package com.trama.trama.reminders

import com.trama.trama.data.model.mylist.TvListEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Clave de "ya avisado / silenciado" de los recordatorios deportivos automáticos
 * ([SportsReminderSupport.autoSuppressionKey]).
 *
 * Caso real (2026-10-04): la clave automática `REMINDER:SPORTS_AUTO:<eventId>` no lleva idTopic, así
 * que tras entregar el aviso no se marcaba nada y el siguiente sync() recreaba el recordatorio con el
 * aviso vencido -> segunda notificación minutos antes del evento.
 */
class SportsReminderSupportSuppressionTest {

    private fun entry(channelId: String, idTopic: String? = null) = TvListEntry(
        channelId = channelId,
        channelName = "DAZN 1",
        channelLogoUrl = "",
        channelStreamUrl = null,
        playlistId = null,
        programName = "Partido",
        programDescription = null,
        programCategory = null,
        startTime = 1_000_000L,
        endTime = 2_000_000L,
        sportsIdTopic = idTopic
    )

    @Test
    fun `clave automatica numerica sin entrada -- se marca por eventId`() {
        assertEquals("event:123", SportsReminderSupport.autoSuppressionKeyFromReminder("REMINDER:SPORTS_AUTO:123", null))
        assertEquals("event:77", SportsReminderSupport.autoSuppressionKeyFromReminder("SPORTS_AUTO:77", null))
    }

    @Test
    fun `la entrada aporta el idTopic -- gana sobre el eventId`() {
        val key = SportsReminderSupport.autoSuppressionKeyFromReminder(
            "REMINDER:SPORTS_AUTO:123",
            entry(channelId = "SPORTS:123", idTopic = "futbol:laliga:123")
        )
        assertEquals("futbol:laliga:123", key)
    }

    @Test
    fun `entrada sin idTopic pero con canal SPORTS -- eventId del canal`() {
        val key = SportsReminderSupport.autoSuppressionKeyFromReminder("REMINDER:SPORTS_AUTO:abc", entry(channelId = "SPORTS:456"))
        assertEquals("abc", key) // sufijo no numérico = idTopic en la propia clave
        val key2 = SportsReminderSupport.autoSuppressionKeyFromReminder("REMINDER:SPORTS_MANUAL:id:9", entry(channelId = "SPORTS:456"))
        assertEquals("event:9", key2)
    }

    @Test
    fun `sin idTopic ni eventId -- no hay clave y no se marca nada`() {
        assertNull(SportsReminderSupport.autoSuppressionKey(null, null))
        assertNull(SportsReminderSupport.autoSuppressionKey("", 0))
        assertNull(SportsReminderSupport.autoSuppressionKeyFromReminder("REMINDER:TV:x:1:Nombre", entry(channelId = "TV:1")))
    }
}

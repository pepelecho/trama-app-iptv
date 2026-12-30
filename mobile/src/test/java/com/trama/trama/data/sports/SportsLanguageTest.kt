package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import com.trama.trama.data.remote.sports.PlayArenaParser
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class SportsLanguageTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val events = JSONObject(
        """
        {"events":[
          {"id":"ev_1","sport":{"id":"futbol","name":"Fútbol"},"competition":null,
           "start":"2026-12-30T10:00:00Z","title":"Alemania - España","titles":null,
           "participants":[{"role":"home","name":"Alemania","names":{"es":"Alemania","en":"Germany"}},
                           {"role":"away","name":"España","names":{"es":"España","en":"Spain"}}],
           "broadcasts":{"ESP":[{"name":"La 1"}]}},
          {"id":"ev_2","sport":{"id":"golf","name":"Golf"},"competition":null,
           "start":"2026-12-30T10:00:00Z","title":"Jornada 1","titles":{"es":"Jornada 1","en":"Day 1"},"participants":[],
           "broadcasts":{"ESP":[{"name":"La 1"}]}}
        ]}
        """
    )

    @After
    fun tearDown() = SportsNames.clear()

    @Test
    fun elTituloSeTraduceSinPerderElEspanol() {
        val english = PlayArenaParser.events(events, "ESP", utc, "en")
        assertEquals(listOf("Alemania - España", "Jornada 1"), english.map { it.evento })
        assertEquals(listOf("Germany - Spain", "Day 1"), english.map { it.eventoLocal })
        assertEquals(listOf("", ""), PlayArenaParser.events(events, "ESP", utc, "es").map { it.eventoLocal })
    }

    @Test
    fun catalogos_nombreEnElIdiomaYClaveEnEspanol() {
        val sports = JSONObject("""{"sports":[{"id":"futbol","name":"Fútbol","names":{"es":"Fútbol","en":"Football"}}]}""")
        assertEquals(mapOf("Fútbol" to "Football"), PlayArenaParser.localizedNames(sports, "sports", "en"))
        val teams = JSONObject("""{"teams":[{"id":"tm_1","sport":"futbol","name":"Alemania","names":{"es":"Alemania","en":"Germany"},"aliases":[]}]}""")
        val team = PlayArenaParser.teams(teams, mapOf("futbol" to "Fútbol"), "", "en").single()
        assertEquals("Germany" to "Alemania", team.nombre to team.traducirA)
    }

    @Test
    fun deporteConNombreDistintoEnElEventoSeTraduceIgual() {
        val json = JSONObject(
            """{"sports":[{"id":"hockey-hielo","name":"Hockey hielo","names":{"es":"Hockey sobre hielo","en":"Ice hockey"}}]}"""
        )
        SportsNames.update(PlayArenaParser.localizedNames(json, "sports", "en"), emptyMap())
        assertEquals("Ice hockey", SportsNames.sport("Hockey hielo"))
        assertEquals("Ice hockey", SportsNames.sport("Hockey sobre hielo"))
        assertEquals("Hockey hielo", SportsNames.spanishSport("Ice hockey"))
    }

    @Test
    fun seMuestraTraducidoYElDibujoSigueSaliendo() {
        SportsNames.update(sports = mapOf("Fútbol" to "Football"), leagues = mapOf("Mundial" to "World Cup"))
        assertEquals("Football", SportsNames.sport("Fútbol"))
        assertEquals("World Cup", SportsNames.league("Mundial"))
        assertEquals("Otro", SportsNames.sport("Otro"))
        assertEquals("futbol", SportsDeporteHelper.drawableNameForSport("Football"))
    }

    @Test
    fun unaReglaEscritaEnOtroIdiomaTambienVale() {
        val event = SportsEventRecord(1, "Alemania - España", "", "Fútbol", "C", "", "", "", eventoLocal = "Germany - Spain")
        val rule = SportsFeaturedRule("r", "Fútbol", "", "Spain", false, false, false, 1)
        assertTrue(SportsFeaturedMatcher.isFeatured(event, listOf(rule)))
    }
}

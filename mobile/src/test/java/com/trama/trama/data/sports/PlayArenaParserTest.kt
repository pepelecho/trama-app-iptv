package com.trama.trama.data.sports

import com.trama.trama.data.remote.sports.PlayArenaParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PlayArenaParserTest {

    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private val base = "http://servidor/imagenes/"

    private val events = JSONObject(
        """
        {"events":[
          {"id":"ev_31","sport":{"id":"futbol","name":"Fútbol"},
           "competition":{"id":"cp_1","gender":"F","name":"Liga F","names":{"es":"Liga F"}},
           "start":"2026-12-30T23:30:00Z","end":"2027-01-01T01:30:00Z","title":"Barcelona - Sevilla","titles":null,
           "broadcasts":{"ESP":[{"name":"Bar TV","bar":true},{"name":"DAZN 1","bar":false},{"name":"DAZN 1","bar":false}],"DEU":[{"name":"Sky","bar":false}]}},
          {"id":"ev_32","sport":{"id":"golf","name":"Golf"},"competition":null,
           "start":"2026-12-30T10:00:00Z","end":null,"title":"Day 1","titles":{"es":"Jornada 1"},
           "broadcasts":{"ESP":[{"name":"M+ Golf","bar":false}]}},
          {"id":"ev_33","sport":{"id":"golf","name":"Golf"},"competition":null,
           "start":"2026-12-30T10:00:00Z","end":null,"title":"Solo fuera","titles":null,
           "broadcasts":{"DEU":[{"name":"Sky","bar":false}]}}
        ]}
        """
    )

    @Test
    fun events_horaLocalCanalesDelPaisYGenero() {
        val list = PlayArenaParser.events(events, "ESP", madrid)
        assertEquals(listOf(31, 32), list.map { it.id })
        val first = list[0]
        assertEquals("2026-12-31 00:30:00", first.fechaInicio)
        assertEquals("2027-01-01 02:30:00", first.fechaFin)
        assertEquals("DAZN 1, Bar TV", first.canal)
        assertEquals("Liga F", first.liga)
        assertEquals("Fútbol", first.deporte)
        assertEquals("F", first.genero)
        assertEquals("Europe/Madrid", first.timezone)
    }

    @Test
    fun events_tituloTraducidoSinCompeticionYSinFin() {
        val golf = PlayArenaParser.events(events, "ESP", madrid)[1]
        assertEquals("Jornada 1", golf.evento)
        assertEquals("", golf.liga)
        assertEquals("", golf.genero)
        assertEquals("2026-12-30 13:00:00", golf.fechaFin) // sin fin: dos horas
    }

    @Test
    fun index_pausaDelPaisOTotalDesactiva() {
        fun index(enabled: Boolean, countries: String) = PlayArenaParser.index(
            JSONObject(
                """{"enabled":$enabled,"paused":{"countries":$countries,"sports":[]},"imageBaseUrl":"imagenes/",
                    "files":[{"path":"all.json","sha256":"abc"}]}"""
            )
        )
        assertTrue(index(true, "[]").isEnabled("ESP"))
        assertTrue(index(true, "[\"DEU\"]").isEnabled("ESP"))
        assertFalse(index(true, "[\"ESP\"]").isEnabled("ESP"))
        assertFalse(index(false, "[]").isEnabled("ESP"))
        assertEquals("abc", index(true, "[]").hashes["all.json"])
    }

    @Test
    fun catalogos_deportesCanalesEquiposYCompeticiones() {
        val sports = PlayArenaParser.sports(JSONObject("""{"sports":[{"id":"futbol","name":"Fútbol"}]}"""))
        assertEquals("Fútbol", sports.single().name)

        val channels = PlayArenaParser.channelLogos(
            JSONObject("""{"channels":[{"name":"Antena 3","aliases":["A3"],"logo":"channels/ESP/a3.webp"},{"name":"Sin","logo":null}]}"""),
            base
        )
        assertEquals("${base}channels/ESP/a3.webp", channels["Antena 3"])
        assertEquals("${base}channels/ESP/a3.webp", channels["A3"])
        assertFalse(channels.containsKey("Sin"))

        val team = PlayArenaParser.teams(
            JSONObject(
                """{"teams":[{"id":"tm_1","sport":"futbol","name":"Barcelona","names":{"es":"Barcelona"},
                    "aliases":["Barça","Μπαρτσελόνα","FCB"],"logo":"teams/b.webp"}]}"""
            ),
            mapOf("futbol" to "Fútbol"), base
        ).single()
        assertEquals("tm_1", team.storageId)
        assertEquals("Barcelona", team.traducirA)
        assertEquals("Barça, FCB", team.equipo)
        assertEquals(listOf("Fútbol"), team.deporte)
        assertTrue(team.ligaIds.isEmpty()) // elegir un equipo no debe limitar la regla a un torneo
        assertEquals("${base}teams/b.webp", team.imagen)

        val league = PlayArenaParser.competitions(
            JSONObject("""{"competitions":[{"id":"cp_1","sport":"futbol","name":"LALIGA","names":{"es":"LALIGA"},"aliases":["La Liga"],"logo":null}]}"""),
            mapOf("futbol" to "Fútbol"), base
        ).single()
        assertEquals("LALIGA", league.traducirA)
        assertEquals("", league.equipo)
        assertEquals(listOf("LALIGA", "La Liga"), league.ligaIds)
        assertEquals(null, league.imagen)
    }
}

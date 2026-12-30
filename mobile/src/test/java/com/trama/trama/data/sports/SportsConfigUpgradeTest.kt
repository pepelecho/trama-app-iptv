package com.trama.trama.data.sports

import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsFeaturedRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsConfigUpgradeTest {

    private fun rule(deporte: String, torneo: String = "", evento: String = "", id: String = "r") =
        SportsFeaturedRule(id, deporte, torneo, evento, true, true, false, 1)

    private fun event(deporte: String, liga: String = "", evento: String = "Uno - Dos", genero: String = "") =
        SportsEventRecord(1, evento, liga, deporte, "C", "", "", "", null, genero)

    @Test
    fun prioridades_uneElFutbolYAbreElMotor() {
        val old = listOf("Fútbol español", "Fútbol internacional", "Baloncesto", "Motor", "Tenis")
        val expected = listOf("Fútbol", "Baloncesto", "Motor", "Fórmula 1", "MotoGP", "Tenis")
        assertEquals(expected, SportsConfigUpgrade.sportNames(old))
        assertEquals(expected, SportsConfigUpgrade.sportNames(expected))
    }

    @Test
    fun prioridades_yaNuevasNoSeTocan() {
        val mine = listOf("Motor", "Fútbol")
        assertEquals(mine, SportsConfigUpgrade.sportNames(mine))
    }

    @Test
    fun reglas_convierteDeportesYNombresYQuitaRepetidas() {
        val upgraded = SportsConfigUpgrade.rules(
            listOf(
                rule("Fútbol español", evento = "At. Madrid", id = "1"),
                rule("Fútbol internacional", evento = "España", id = "2"),
                rule("Fútbol español", evento = "España", id = "3"),
                rule("Motor", torneo = "F1", id = "4")
            )
        )
        assertEquals(listOf("1", "2", "4"), upgraded.map { it.id })
        assertEquals("Fútbol" to "Atlético de Madrid", upgraded[0].deporte to upgraded[0].evento)
        assertEquals("Fórmula 1" to "", upgraded[2].deporte to upgraded[2].torneo)
    }

    @Test
    fun dibujos_losNombresNuevosTienenElSuyo() {
        assertEquals("futbol", SportsDeporteHelper.drawableNameForSport("Fútbol"))
        assertEquals("artesmarciales", SportsDeporteHelper.drawableNameForSport("Artes marciales"))
        assertEquals("motociclismo", SportsDeporteHelper.drawableNameForSport("MotoGP"))
    }

    @Test
    fun destacados_elDeporteSeComparaEntero() {
        val football = listOf(rule("Fútbol"))
        assertTrue(SportsFeaturedMatcher.isFeatured(event("Fútbol"), football))
        assertFalse(SportsFeaturedMatcher.isFeatured(event("Fútbol sala"), football))
        assertFalse(SportsFeaturedMatcher.isFeatured(event("Fútbol americano"), football))
    }

    @Test
    fun destacados_unaReglaSinDeporteValeParaTodos() {
        val rules = listOf(rule("", evento = "Uno"))
        assertTrue(SportsFeaturedMatcher.isFeatured(event("Fútbol sala"), rules))
    }

    @Test
    fun destacados_elGeneroDeLaApiExcluyeElFemenino() {
        val rules = listOf(rule("Fútbol"))
        assertFalse(SportsFeaturedMatcher.isFeatured(event("Fútbol", liga = "Primera", genero = "F"), rules))
        assertTrue(SportsFeaturedMatcher.isFeatured(event("Fútbol", liga = "Primera", genero = "M"), rules))
    }
}

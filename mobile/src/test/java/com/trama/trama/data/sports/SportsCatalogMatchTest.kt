package com.trama.trama.data.sports

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsCatalogMatchTest {

    private val catalog = listOf("Fútbol", "Tenis", "Hockey hielo")

    @After
    fun tearDown() = SportsNames.clear()

    @Test
    fun soloEntranLosDeportesDeLaLista() {
        assertEquals(listOf("Fútbol", "Tenis"), SportsCatalogMatch.onlyListed(listOf("futbol", "Petanca", "TENIS", "Fútbol"), catalog))
    }

    @Test
    fun valeElNombreEnElIdiomaDeLaApp() {
        SportsNames.update(mapOf("Hockey hielo" to "Ice hockey"), emptyMap())
        assertEquals(listOf("Hockey hielo"), SportsCatalogMatch.onlyListed(listOf("ice hockey", "Ice hockey"), catalog))
    }
}

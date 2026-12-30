package com.trama.trama.data.sports

import com.trama.trama.data.remote.sports.SportsCountrySupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.TimeZone

class SportsCountryTest {

    private fun zone(country: String, device: String) =
        SportsTimeZone.forCountry(country, TimeZone.getTimeZone(device)).id

    @Test
    fun cadaPaisDeLaApiTieneSuCodigo() {
        val codes = listOf("ES", "EA", "DE", "IT", "FR", "GB", "PT", "US")
        assertEquals(
            listOf("ESP", "ESP", "DEU", "ITA", "FRA", "GBR", "PRT", "USA"),
            codes.map { SportsCountrySupport.apiRegionKey(it) }
        )
        assertFalse(SportsCountrySupport.isAvailable("AR"))
    }

    @Test
    fun siElAparatoEstaEnElPaisMandaSuZona() {
        assertEquals("Atlantic/Canary", zone("ES", "Atlantic/Canary"))
        assertEquals("America/Los_Angeles", zone("US", "America/Los_Angeles"))
        assertEquals("America/Indiana/Knox", zone("US", "America/Indiana/Knox"))
        assertEquals("Atlantic/Azores", zone("PT", "Atlantic/Azores"))
    }

    @Test
    fun siElegiOtroPaisSeUsaSuZonaPrincipal() {
        assertEquals("Europe/London", zone("GB", "Europe/Madrid"))
        assertEquals("America/New_York", zone("US", "Europe/Madrid"))
        assertEquals("Europe/Madrid", zone("ES", "America/New_York"))
        assertEquals("Africa/Ceuta", zone("EA", "Europe/Paris"))
    }

    @Test
    fun paisSinDeportesDejaLaZonaDelAparato() {
        assertEquals("America/Bogota", zone("CO", "America/Bogota"))
    }
}

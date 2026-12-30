package com.trama.trama.data.sports

import java.util.TimeZone

/**
 * Zona en la que se MUESTRAN las horas de Deportes, según el país elegido. Si el aparato está en
 * una zona de ese país (Canarias, costa oeste de EE. UU., Azores…) manda la del aparato; si se ha
 * elegido otro país, su zona principal. Los instantes no cambian, solo cómo se enseñan.
 */
object SportsTimeZone {

    /** La primera de cada lista es la principal. */
    private val zonesByCountry = mapOf(
        "ES" to listOf("Europe/Madrid", "Africa/Ceuta", "Atlantic/Canary"),
        "EA" to listOf("Africa/Ceuta"),
        "DE" to listOf("Europe/Berlin", "Europe/Busingen"),
        "IT" to listOf("Europe/Rome"),
        "FR" to listOf(
            "Europe/Paris", "America/Martinique", "America/Guadeloupe", "America/Cayenne",
            "Indian/Reunion", "Indian/Mayotte"
        ),
        "GB" to listOf("Europe/London"),
        "PT" to listOf("Europe/Lisbon", "Atlantic/Madeira", "Atlantic/Azores"),
        "US" to listOf(
            "America/New_York", "America/Chicago", "America/Denver", "America/Los_Angeles",
            "America/Phoenix", "America/Detroit", "America/Boise", "America/Menominee",
            "America/Anchorage", "America/Juneau", "America/Sitka", "America/Metlakatla",
            "America/Yakutat", "America/Nome", "America/Adak", "Pacific/Honolulu"
        )
    )
    private val usZonePrefixes = listOf("America/Indiana/", "America/Kentucky/", "America/North_Dakota/", "US/")

    fun forCountry(countryCode: String, device: TimeZone = TimeZone.getDefault()): TimeZone {
        val zones = zonesByCountry[countryCode] ?: return device
        val deviceIsThere = device.id in zones ||
            (countryCode == "US" && usZonePrefixes.any { device.id.startsWith(it) })
        return if (deviceIsThere) device else TimeZone.getTimeZone(zones.first())
    }
}

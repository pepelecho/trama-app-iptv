package com.trama.trama.data.remote.sports

import com.trama.trama.BuildConfig

/**
 * API de Play Arena: archivos JSON estáticos publicados en GitHub (play-arena-api). Las rutas son
 * relativas a [BASE_URL], así que para cambiar de alojamiento solo hay que cambiar esa dirección.
 */
object SportsApiUrls {

    private const val BASE_URL = BuildConfig.SPORTS_BASE_URL

    data class Endpoints(
        /** Código de país de la API (ESP): de él salen los canales de cada evento. */
        val country: String,
        val index: String,
        val events: String,
        val sports: String,
        val channels: String,
        val teams: String,
        val competitions: String,
        val images: String
    )

    fun endpointsFor(countryCode: String): Endpoints? {
        val country = SportsCountrySupport.apiRegionKey(countryCode) ?: return null
        return Endpoints(
            country = country,
            index = "$BASE_URL/index.json",
            events = "$BASE_URL/countries/$country.json",
            sports = "$BASE_URL/catalog/sports.json",
            channels = "$BASE_URL/catalog/channels/$country.json",
            teams = "$BASE_URL/catalog/teams.json",
            competitions = "$BASE_URL/catalog/competitions.json",
            images = "$BASE_URL/imagenes/"
        )
    }
}

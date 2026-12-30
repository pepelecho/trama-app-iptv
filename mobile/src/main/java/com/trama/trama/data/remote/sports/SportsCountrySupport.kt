package com.trama.trama.data.remote.sports

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.common.AppData

/**
 * Países/zonas con sección de deportes disponible y su código en la API.
 */
object SportsCountrySupport {

    /** Código legacy (CE) del selector durante la división errónea Ceuta/Melilla. */
    private const val LEGACY_CEUTA_MELILLA_CODE = "CE"

    /** Código del selector de país → código en la API. Los demás países no tienen eventos. */
    private val apiRegionKeyByCountry = mapOf(
        "ES" to "ESP",
        AppData.CEUTA_MELILLA_CODE to "ESP",
        LEGACY_CEUTA_MELILLA_CODE to "ESP",
        "DE" to "DEU",
        "IT" to "ITA",
        "FR" to "FRA",
        "GB" to "GBR",
        "PT" to "PRT",
        "US" to "USA"
    )

    fun normalize(countryCode: String): String =
        countryCode.trim().uppercase()

    fun effectiveCountryCode(countryCode: String): String {
        val normalized = normalize(countryCode).ifBlank { AppConfig.DEFAULT_COUNTRY }
        return when (normalized) {
            LEGACY_CEUTA_MELILLA_CODE -> AppData.CEUTA_MELILLA_CODE
            else -> normalized
        }
    }

    fun isAvailable(countryCode: String): Boolean =
        effectiveCountryCode(countryCode) in apiRegionKeyByCountry

    fun apiRegionKey(countryCode: String): String? =
        apiRegionKeyByCountry[effectiveCountryCode(countryCode)]
            ?: apiRegionKeyByCountry[normalize(countryCode)]
}

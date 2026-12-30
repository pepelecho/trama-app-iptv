package com.trama.trama.ui.common

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.AppConfig
import java.util.Locale

object AppData {

    private val languageOptions = listOf("en", "es", "fr", "it", "de", "pt")

    private fun languageLabelRes(code: String): Int = when (code) {
        "en" -> R.string.language_name_en
        "fr" -> R.string.language_name_fr
        "it" -> R.string.language_name_it
        "de" -> R.string.language_name_de
        "pt" -> R.string.language_name_pt
        else -> R.string.language_name_es
    }

    fun languageLabels(context: Context): List<String> =
        languageOptions.map { context.getString(languageLabelRes(it)) }

    /** Código ISO reservado para Ceuta y Melilla (no confundir con ML = Mali). */
    const val CEUTA_MELILLA_CODE = "EA"

    /** Código legacy usado brevemente al dividir Ceuta/Melilla por error. */
    private const val LEGACY_CEUTA_MELILLA_CODE = "CE"

    private fun ceutaMelillaLabel(): String {
        val name = runCatching {
            Locale.Builder()
                .setRegion(CEUTA_MELILLA_CODE)
                .build()
                .displayCountry
        }.getOrNull()
        return if (!name.isNullOrBlank() && !name.equals(CEUTA_MELILLA_CODE, ignoreCase = true)) {
            "${getFlagEmoji(CEUTA_MELILLA_CODE)} $name"
        } else {
            "🇪🇸 Ceuta y Melilla"
        }
    }

    private val extraRegionOptions by lazy {
        val isoCodes = Locale.getISOCountries().map { it.uppercase() }.toSet()
        if (CEUTA_MELILLA_CODE.uppercase() in isoCodes) {
            emptyList()
        } else {
            listOf(CEUTA_MELILLA_CODE to ceutaMelillaLabel())
        }
    }

    private val countryOptions by lazy {
        val isoOptions = Locale.getISOCountries()
            .map { code ->
                val countryName = Locale.Builder()
                    .setRegion(code)
                    .build()
                    .displayCountry

                code to "${getFlagEmoji(code)} $countryName"
            }
        (isoOptions + extraRegionOptions)
            .distinctBy { it.first.uppercase() }
            .sortedBy { it.second }
    }

    val COUNTRIES by lazy {
        countryOptions.map { it.second }
    }

    fun languageCodeAt(index: Int): String =
        languageOptions.getOrElse(index) { languageOptions.first() }

    fun languageIndexFor(code: String): Int =
        languageOptions.indexOfFirst { it.equals(code, ignoreCase = true) }
            .takeIf { it >= 0 }
            ?: languageOptions.indexOfFirst { it == AppConfig.DEFAULT_LANGUAGE }

    fun countryCodeAt(index: Int): String =
        countryOptions.getOrElse(index) { countryOptions.first() }.first

    fun countryIndexFor(code: String): Int {
        val normalized = code.trim().uppercase()
        val resolved = when (normalized) {
            LEGACY_CEUTA_MELILLA_CODE -> CEUTA_MELILLA_CODE
            else -> normalized
        }
        return countryOptions.indexOfFirst { it.first.equals(resolved, ignoreCase = true) }
            .takeIf { it >= 0 }
            ?: countryOptions.indexOfFirst {
                it.first.equals(AppConfig.DEFAULT_COUNTRY, ignoreCase = true)
            }
    }

    fun getFlagEmoji(
        countryCode: String
    ): String {

        return countryCode
            .uppercase()
            .map {
                Character.toChars(
                    it.code + 127397
                ).concatToString()
            }
            .joinToString("")
    }
}

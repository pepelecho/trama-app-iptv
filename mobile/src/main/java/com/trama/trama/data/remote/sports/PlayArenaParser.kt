package com.trama.trama.data.remote.sports

import com.trama.trama.data.model.sports.SportsCatalogItem
import com.trama.trama.data.model.sports.SportsEventRecord
import com.trama.trama.data.model.sports.SportsLeagueRecord
import com.trama.trama.data.model.sports.SportsTeamRecord
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Traduce los archivos JSON de la API de Play Arena a los modelos de la app.
 * Funciones puras: sin red ni base de datos.
 */
object PlayArenaParser {

    private const val DEFAULT_DURATION_MS = 2 * 60 * 60 * 1000L
    private const val MAX_ALIASES = 8
    private val latinText = Regex("[\\u0000-\\u024F\\u2019]+")

    data class Index(
        val enabled: Boolean,
        val pausedCountries: List<String>,
        val imageBaseUrl: String,
        /** Ruta de cada archivo publicado → huella SHA-256: sirve para no volver a bajar lo que no cambia. */
        val hashes: Map<String, String>
    ) {
        fun isEnabled(country: String): Boolean = enabled && country !in pausedCountries
    }

    fun index(json: JSONObject): Index = Index(
        enabled = json.optBoolean("enabled", true),
        pausedCountries = json.optJSONObject("paused")?.optJSONArray("countries").strings(),
        imageBaseUrl = json.text("imageBaseUrl"),
        hashes = json.optJSONArray("files").objects().associate { it.text("path") to it.text("sha256") }
    )

    /** Solo los eventos que se emiten en [country], con las horas en la zona [zone]. */
    fun events(json: JSONObject, country: String, zone: TimeZone, language: String = "es"): List<SportsEventRecord> {
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val local = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }

        return json.optJSONArray("events").objects().mapNotNull { event ->
            val channels = event.optJSONObject("broadcasts")?.optJSONArray(country).objects()
                .sortedBy { it.optBoolean("bar") }
                .map { it.text("name").replace(",", " ").trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val id = event.text("id").substringAfter('_').toIntOrNull()
            val start = runCatching { utc.parse(event.text("start")) }.getOrNull()
            if (channels.isEmpty() || id == null || start == null) return@mapNotNull null
            val end = runCatching { utc.parse(event.text("end")) }.getOrNull()
                ?: Date(start.time + DEFAULT_DURATION_MS)
            val competition = event.optJSONObject("competition")

            SportsEventRecord(
                id = id,
                evento = event.optJSONObject("titles")?.text("es").orEmpty().ifBlank { event.text("title") },
                liga = competition?.spanishName().orEmpty(),
                deporte = event.optJSONObject("sport")?.text("name").orEmpty(),
                canal = channels.joinToString(", "),
                fechaInicio = local.format(start),
                fechaFin = local.format(end),
                timezone = zone.id,
                idTopic = null,
                genero = competition?.text("gender").orEmpty(),
                eventoLocal = if (language == "es") "" else event.titleIn(language)
            )
        }
    }

    /**
     * Nombre en español → nombre en [language], de la lista [key] (sports, competitions).
     * Los eventos pueden traer `name` («Hockey hielo») en vez de `names.es` («Hockey sobre hielo»):
     * sirven los dos, y `name` va el último para que la vuelta al español devuelva ese.
     */
    fun localizedNames(json: JSONObject, key: String, language: String): Map<String, String> = buildMap {
        json.optJSONArray(key).objects().forEach {
            val localized = it.nameIn(language)
            put(it.spanishName(), localized)
            put(it.text("name").ifBlank { it.spanishName() }, localized)
        }
    }

    /** Duelos: los nombres de los dos participantes; el resto, el título traducido. */
    private fun JSONObject.titleIn(language: String): String {
        val participants = optJSONArray("participants").objects()
        if (participants.size == 2) {
            return participants.sortedBy { it.text("role") != "home" }.joinToString(" - ") { it.nameIn(language) }
        }
        return optJSONObject("titles")?.text(language).orEmpty()
    }

    private fun JSONObject.nameIn(language: String): String =
        optJSONObject("names")?.text(language).orEmpty().ifBlank { spanishName() }

    fun sports(json: JSONObject): List<SportsCatalogItem> =
        json.optJSONArray("sports").objects()
            .map { SportsCatalogItem(name = it.text("name"), logo = null) }
            .filter { it.name.isNotBlank() }

    /** Sigla de sport.id (futbol) → nombre visible (Fútbol). */
    fun sportNamesById(json: JSONObject): Map<String, String> =
        json.optJSONArray("sports").objects().associate { it.text("id") to it.text("name") }

    /** Nombre o alias de canal → dirección de su logo. */
    fun channelLogos(json: JSONObject, imageBase: String): Map<String, String> = buildMap {
        json.optJSONArray("channels").objects().forEach { channel ->
            val logo = channel.logoUrl(imageBase) ?: return@forEach
            channel.optJSONArray("aliases").strings().forEach { put(it, logo) }
            put(channel.text("name"), logo)
        }
    }

    fun teams(
        json: JSONObject,
        sportNames: Map<String, String>,
        imageBase: String,
        language: String = "es"
    ): List<SportsTeamRecord> =
        json.optJSONArray("teams").objects().map { team ->
            val id = team.text("id")
            val name = team.spanishName()
            SportsTeamRecord(
                storageId = id,
                id = id,
                nombre = team.nameIn(language),
                imagen = team.logoUrl(imageBase),
                // los otros nombres, para que el buscador encuentre «Barça»
                equipo = team.latinAliases(name).joinToString(", "),
                deporte = listOfNotNull(sportNames[team.text("sport")]),
                ligaIds = emptyList(),
                traducirA = name
            )
        }

    fun competitions(
        json: JSONObject,
        sportNames: Map<String, String>,
        imageBase: String,
        language: String = "es"
    ): List<SportsLeagueRecord> =
        json.optJSONArray("competitions").objects().map { competition ->
            val name = competition.spanishName()
            SportsLeagueRecord(
                id = competition.text("id"),
                nombre = competition.nameIn(language),
                imagen = competition.logoUrl(imageBase),
                equipo = "",
                deporte = listOfNotNull(sportNames[competition.text("sport")]),
                ligaIds = listOf(name) + competition.latinAliases(name),
                traducirA = name
            )
        }

    private fun JSONObject.latinAliases(name: String): List<String> =
        optJSONArray("aliases").strings()
            .filter { it != name && ',' !in it && latinText.matches(it) }
            .take(MAX_ALIASES)

    private fun JSONObject.spanishName(): String =
        optJSONObject("names")?.text("es").orEmpty().ifBlank { text("name") }

    private fun JSONObject.logoUrl(imageBase: String): String? =
        text("logo").takeIf { it.isNotBlank() }?.let { imageBase + it }

    /** optString devuelve "null" para un null de JSON; aquí es cadena vacía. */
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
}

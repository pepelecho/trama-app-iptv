package com.trama.trama.data.search

import com.trama.trama.data.analysis.CatalogTitleNormalizer
import com.trama.trama.data.sports.SportsTextUtils
import java.text.Normalizer
import java.util.Locale

object SearchTextMatcher {

    const val MIN_QUERY_LENGTH = 2

    /** Marcas diacríticas que deja la descomposición NFD (tildes, diéresis, virgulillas...). */
    private val DIACRITIC_MARKS = Regex("\\p{M}+")

    /** Todo lo que no sea letra, dígito o espacio (ya sin diacríticos). */
    private val SPECIAL_CHARACTERS = Regex("""[^\p{L}\p{N}\s]""")

    private val WHITESPACE_RUN = Regex("""\s+""")

    fun normalizeCatalogQuery(query: String): String = CatalogTitleNormalizer.normalize(query)

    fun normalizeSportsQuery(query: String): String = SportsTextUtils.normalizar(query)

    /**
     * Normalización de texto para COMPARAR en una búsqueda: se aplica igual a lo que escribe el
     * usuario y al texto sobre el que se compara (títulos, descripciones, nombres de canal o de
     * programa), así "Canción", "cancion" y "CANCIÓN" son lo mismo.
     *
     *  1. NFD: separa cada letra de su tilde ("é" -> "e" + marca).
     *  2. Se eliminan las marcas diacríticas.
     *  3. Minúsculas (sin depender del idioma del dispositivo).
     *  4. Los caracteres especiales (puntuación, símbolos) pasan a espacio y se colapsan.
     *
     * Es el mismo criterio que `CatalogTitleNormalizer.normalize` (con el que se guardan
     * `nameNormalized`/`titleNormalized`), sin sus reglas propias de títulos (prefijos de país,
     * año final), que no tienen sentido en una descripción.
     */
    fun normalizeText(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val stripped = Normalizer.normalize(text, Normalizer.Form.NFD).replace(DIACRITIC_MARKS, "")
        return stripped
            .lowercase(Locale.ROOT)
            .replace(SPECIAL_CHARACTERS, " ")
            .replace(WHITESPACE_RUN, " ")
            .trim()
    }

    /**
     * ¿[text] contiene [normalizedQuery] (ya pasado por [normalizeText] / [normalizeCatalogQuery])?
     * Normaliza [text] antes de comparar; una consulta vacía no casa con nada.
     */
    fun matches(text: String?, normalizedQuery: String): Boolean =
        normalizedQuery.isNotEmpty() && normalizeText(text).contains(normalizedQuery)

    /** Patrón LIKE (`%palabra%palabra%`) para buscar por título normalizado en SQLite. */
    fun likePattern(normalizedQuery: String): String =
        normalizedQuery.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(separator = "%", prefix = "%", postfix = "%")
}

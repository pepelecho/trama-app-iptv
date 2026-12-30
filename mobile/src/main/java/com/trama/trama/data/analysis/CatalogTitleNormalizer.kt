package com.trama.trama.data.analysis

import java.text.Normalizer
import java.util.Locale

object CatalogTitleNormalizer {

    /** Prefijos de país/idioma: ES|, NL|, PT|, etc. */
    private val COUNTRY_PREFIX = Regex("""^(?:[A-Z]{2}\s*[|\-–—]\s*)+""", RegexOption.IGNORE_CASE)

    /** Etiquetas entre corchetes al inicio, p. ej. LAT o SUB. */
    private val BRACKET_PREFIX = Regex("""^(?:\[[^]]+]\s*)+""")

    /** Año al final: (2016), [2016], (2016-2019) */
    private val YEAR_SUFFIX = Regex(
        """\s*[(\[]\s*(?:19|20)\d{2}(?:\s*[\-–—]\s*(?:19|20)\d{2})?\s*[)\]]\s*$"""
    )

    /** Año al final con guion: Hermanito - 2026 */
    private val DASH_YEAR_SUFFIX = Regex("""\s*[\-–—]\s*(?:19|20)\d{2}\s*$""")

    private val YEAR_IN_BRACKETS = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")

    private val YEAR_AFTER_DASH = Regex("""[\-–—]\s*((?:19|20)\d{2})\s*$""")

    /** Marcas diacríticas resultantes de la descomposición NFD (acentos, virgulillas, etc.). */
    private val DIACRITIC_MARKS = Regex("\\p{M}+")

    /** Cualquier carácter que no sea letra, dígito o espacio, ya sin diacríticos. */
    private val NON_ALPHANUMERIC = Regex("""[^\p{L}\p{N}\s]""")

    private val WHITESPACE_RUN = Regex("""\s+""")

    /**
     * Los tres patrones de arriba se compilan una sola vez a nivel de objeto — antes se creaban
     * con `Regex(...)` dentro del propio cuerpo de esta función, es decir, una recompilación de
     * `Pattern` completa (cara, sobre todo con clases Unicode `\p{...}`) por cada canción/película/
     * serie del catálogo. Con catálogos de decenas de miles de elementos esto dominaba por completo
     * el tiempo de mapeo a entidad Room (medido: ~0.4ms/ítem solo en esta función, frente a
     * bajo la duración de la fase de canales, que no llama a `normalize()`).
     */
    fun normalize(title: String): String {
        var result = title.trim()
        while (true) {
            val stripped = stripOnePrefix(result)
            if (stripped == result) break
            result = stripped
        }
        result = YEAR_SUFFIX.replace(result, "")
        result = DASH_YEAR_SUFFIX.replace(result, "")
        result = removeDiacritics(result).lowercase(Locale.ROOT)
        result = result.replace(NON_ALPHANUMERIC, " ")
        result = result.replace(WHITESPACE_RUN, " ").trim()
        return result
    }

    fun extractYear(title: String): Int? {
        YEAR_AFTER_DASH.find(title.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return YEAR_IN_BRACKETS.findAll(title).mapNotNull { match ->
            match.groupValues.getOrNull(1)?.toIntOrNull()
        }.lastOrNull()
    }

    private fun stripOnePrefix(title: String): String {
        var result = title.trim()
        COUNTRY_PREFIX.find(result)?.let { match ->
            result = result.removeRange(match.range).trim()
        }
        BRACKET_PREFIX.find(result)?.let { match ->
            result = result.removeRange(match.range).trim()
        }
        return result
    }

    private fun removeDiacritics(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
        return normalized.replace(DIACRITIC_MARKS, "")
    }
}
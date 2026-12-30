package com.trama.trama.data.catalog

import com.trama.trama.data.analysis.CatalogTitleNormalizer

internal object CatalogGenreParser {

    private val SEPARATORS = Regex("""[,/|;]+|&""")

    fun parse(genre: String?): Set<String> {
        if (genre.isNullOrBlank()) return emptySet()
        return genre.split(SEPARATORS)
            .asSequence()
            .map(::normalizeToken)
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun normalizeToken(token: String): String {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return ""
        return CatalogTitleNormalizer.normalize(trimmed)
    }

    fun parseRating(raw: String?): Double {
        if (raw.isNullOrBlank()) return 0.0
        val cleaned = raw.trim().substringBefore('/').trim()
        return cleaned.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    }

    fun parseYear(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val fourDigit = Regex("""(19|20)\d{2}""")
        fourDigit.find(raw)?.value?.toIntOrNull()?.let { return it }
        return CatalogTitleNormalizer.extractYear(raw) ?: 0
    }

    fun itemKey(playlistId: Long?, itemId: String): String =
        "${playlistId ?: 0L}:$itemId"

    fun dedupeKey(playlistId: Long, name: String, year: String?): String {
        val normalizedName = CatalogTitleNormalizer.normalize(name)
        val parsedYear = parseYear(year)
        return "$playlistId:$normalizedName:$parsedYear"
    }
}

package com.trama.trama.data.analysis

data class SeriesEpisodeInfo(
    /** Nombre recortado (símbolos/espacios de borde limpiados) — SOLO para agrupar episodios de
     *  la misma serie ([com.trama.trama.data.repository.PlaylistAnalyzer.groupSeries]). NO usar
     *  como identidad persistente: ver [exactSeriesName]. */
    val seriesName: String,
    /**
     * Título original con ÚNICAMENTE el patrón de temporada/episodio recortado (p. ej. "S01E02")
     * — sin el `.trim()`/limpieza de símbolos adicional que sí lleva [seriesName]. Es lo más
     * cercano a "el nombre exacto de la serie" que hay disponible en un M3U (el formato no tiene
     * un campo de nombre de serie independiente del episodio): se usa como identidad persistente
     * ([com.trama.trama.data.model.catalog.CatalogIdentity.m3uSeriesId]), nunca para agrupar.
     */
    val exactSeriesName: String,
    val season: Int?,
    val episode: Int
)

object SeriesInfoExtractor {

    private val seasonEpisodePatterns = listOf(
        Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,2})\b"""),
        Regex("""(?i)\b(\d{1,2})x(\d{1,2})\b"""),
        Regex("""(?i)Temporada\s+(\d+)\s+Episodio\s+(\d+)"""),
        Regex("""(?i)Season\s+(\d+)\s+Episode\s+(\d+)""")
    )

    private val episodeOnlyPatterns = listOf(
        Regex("""(?i)\bEpisodio\s+(\d+)\b"""),
        Regex("""(?i)\bEpisode\s+(\d+)\b"""),
        Regex("""(?i)\bCap[ií]tulo\s+(\d+)\b""")
    )

    fun extract(title: String): SeriesEpisodeInfo? {
        for (pattern in seasonEpisodePatterns) {
            val match = pattern.find(title) ?: continue
            val season = match.groupValues[1].toIntOrNull()
            val episode = match.groupValues[2].toIntOrNull() ?: continue
            return SeriesEpisodeInfo(
                seriesName = cleanSeriesName(title, match.range),
                exactSeriesName = title.removeRange(match.range),
                season = season,
                episode = episode
            )
        }

        for (pattern in episodeOnlyPatterns) {
            val match = pattern.find(title) ?: continue
            val episode = match.groupValues[1].toIntOrNull() ?: continue
            return SeriesEpisodeInfo(
                seriesName = cleanSeriesName(title, match.range),
                exactSeriesName = title.removeRange(match.range),
                season = null,
                episode = episode
            )
        }

        return null
    }

    private fun cleanSeriesName(title: String, matchedRange: IntRange): String {
        var name = title.removeRange(matchedRange).trim()
        name = name.trim(',', '-', ' ', '.')
        name = name.replace(Regex("""(?i)\s+Episodio\s+\d+.*$"""), "").trim()
        name = name.replace(Regex("""(?i)\s+Episode\s+\d+.*$"""), "").trim()
        return name.ifBlank { title.trim() }
    }
}

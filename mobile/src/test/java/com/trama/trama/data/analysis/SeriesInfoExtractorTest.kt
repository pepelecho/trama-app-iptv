package com.trama.trama.data.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SeriesInfoExtractorTest {

    @Test
    fun exactSeriesName_onlyRemovesTheSeasonEpisodePattern_noFurtherCleanup() {
        // "seriesName" (agrupación) recorta el separador " - " sobrante; "exactSeriesName"
        // (identidad) NO debe hacerlo — solo se quita el propio "S01E02".
        val info = SeriesInfoExtractor.extract("The Walking Dead: Daryl Dixon 2 - S01E02")
        requireNotNull(info)
        assertEquals("The Walking Dead: Daryl Dixon 2 - ", info.exactSeriesName)
        assertEquals("The Walking Dead: Daryl Dixon 2", info.seriesName)
        assertNotEquals(info.seriesName, info.exactSeriesName)
    }

    @Test
    fun exactSeriesName_preservesCaseSpacingSymbolsAndNumbers() {
        val info = SeriesInfoExtractor.extract("  Extraño Título: 2024!! S02E10")
        requireNotNull(info)
        assertEquals("  Extraño Título: 2024!! ", info.exactSeriesName)
    }

    @Test
    fun exactSeriesName_episodeOnlyPattern_preservesEverythingElse() {
        val info = SeriesInfoExtractor.extract("Mi Serie - Episodio 5")
        requireNotNull(info)
        // El patrón "Episodio 5" completo se recorta en ambos casos (es lo que hace coincidir el
        // episodio); la diferencia es que seriesName además limpia el separador "- " sobrante y
        // exactSeriesName lo conserva tal cual.
        assertEquals("Mi Serie", info.seriesName)
        assertEquals("Mi Serie - ", info.exactSeriesName)
    }

    @Test
    fun extract_returnsNullWhenNoSeasonEpisodePatternMatches() {
        // Caso real que fuerza el respaldo de PlaylistAnalyzer.groupSeries() a `first.name` (el
        // título crudo del episodio) en vez de cualquier nombre normalizado: sin patrón de
        // temporada/episodio reconocible, extract() no devuelve ni seriesName ni exactSeriesName.
        assertEquals(null, SeriesInfoExtractor.extract("Título sin ningún patrón reconocible"))
    }
}

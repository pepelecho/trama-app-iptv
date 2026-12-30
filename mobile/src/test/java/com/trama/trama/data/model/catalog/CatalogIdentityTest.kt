package com.trama.trama.data.model.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CatalogIdentityTest {

    @Test
    fun xtreamSeriesId_usesRealSeriesIdWhenPresent() {
        assertEquals(
            "123",
            CatalogIdentity.xtreamSeriesId(seriesId = "123", exactName = "Breaking Bad")
        )
    }

    @Test
    fun xtreamSeriesId_fallsBackToExactNameWhenSeriesIdMissing() {
        assertEquals(
            "Breaking Bad 2008",
            CatalogIdentity.xtreamSeriesId(seriesId = null, exactName = "Breaking Bad 2008")
        )
    }

    @Test
    fun xtreamSeriesId_fallsBackToExactNameWhenSeriesIdBlank() {
        assertEquals(
            "Breaking Bad 2008",
            CatalogIdentity.xtreamSeriesId(seriesId = "", exactName = "Breaking Bad 2008")
        )
    }

    @Test
    fun xtreamSeriesId_preservesNameExactlyWithoutAnyTransformation() {
        // Ejemplo del encargo: el nombre debe conservarse completo y exactamente igual.
        assertEquals(
            "The Walking Dead: Daryl Dixon 2",
            CatalogIdentity.xtreamSeriesId(seriesId = null, exactName = "The Walking Dead: Daryl Dixon 2")
        )
    }

    @Test
    fun xtreamSeriesId_fallbackNamesThatDifferOnlyBySpacingOrCaseAreDifferentIdentities() {
        val variants = listOf(
            "Breaking Bad 2008",
            "breaking bad 2008",
            "Breaking Bad",
            "Breaking Bad 2008 "
        )
        val identities = variants.map { CatalogIdentity.xtreamSeriesId(seriesId = null, exactName = it) }

        // Cada variante debe producir una identidad distinta: ninguna normalización (minúsculas,
        // recorte de espacios, etc.) debe colapsarlas entre sí.
        assertEquals(identities.size, identities.toSet().size)
        for (i in variants.indices) {
            assertEquals(variants[i], identities[i])
        }
        assertNotEquals(identities[0], identities[1])
        assertNotEquals(identities[0], identities[2])
        assertNotEquals(identities[0], identities[3])
    }

    @Test
    fun m3uSeriesId_returnsTheExactNameAsIsWithoutFurtherTransformation() {
        // El nombre exacto (SeriesEpisodeInfo.exactSeriesName) llega ya resuelto desde
        // PlaylistAnalyzer.groupSeries(): esta función no debe aplicar NINGUNA transformación
        // adicional (ni trim, ni minúsculas, ni recorte de símbolos) — se comprueba conservando
        // deliberadamente espacios y símbolos "sucios" en la entrada.
        assertEquals(
            "  The Walking Dead: Daryl Dixon 2 -  ",
            CatalogIdentity.m3uSeriesId("  The Walking Dead: Daryl Dixon 2 -  ")
        )
        assertEquals("Stranger Things", CatalogIdentity.m3uSeriesId("Stranger Things"))
    }

    @Test
    fun movieId_usesStreamIdWhenPresent() {
        assertEquals("42", CatalogIdentity.movieId(streamId = "42", url = "https://example.com/42.mp4"))
    }

    @Test
    fun movieId_fallsBackToUrlWhenStreamIdMissing() {
        assertEquals(
            "https://example.com/movie.mp4",
            CatalogIdentity.movieId(streamId = null, url = "https://example.com/movie.mp4")
        )
    }

    @Test
    fun movieId_isNullWhenNeitherStreamIdNorUrlAreUsable() {
        assertEquals(null, CatalogIdentity.movieId(streamId = null, url = null))
        assertEquals(null, CatalogIdentity.movieId(streamId = "  ", url = ""))
    }
}

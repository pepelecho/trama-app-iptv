package com.trama.trama.data.local.mapper

import com.trama.trama.data.local.enums.CategoryKind
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogEnrichedDetails
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.PlaylistAnalysisResult
import com.trama.trama.data.model.playlists.XtreamCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryDetailMappersTest {

    @Test
    fun analysisResultMapsToCategoryEntities() {
        val result = PlaylistAnalysisResult(
            playlistType = PlaylistType.XTREAM,
            channels = emptyList(),
            movies = emptyList(),
            series = emptyList(),
            liveCategories = listOf(XtreamCategory("1", "News")),
            vodCategories = listOf(XtreamCategory("2", "Movies")),
            seriesCategories = listOf(XtreamCategory("3", "Series"))
        )

        val entities = result.toCategoryEntities(playlistId = 7L)

        assertEquals(3, entities.size)
        assertEquals(CategoryKind.LIVE, entities[0].kind)
        assertEquals("1", entities[0].categoryId)
        assertEquals(CategoryKind.VOD, entities[1].kind)
        assertEquals(CategoryKind.SERIES, entities[2].kind)
        assertEquals(7L, entities[0].playlistId)
    }

    @Test
    fun seriesDetailsRoundTripPreservesEpisodes() {
        val details = CatalogEnrichedDetails(
            title = "Show",
            plot = "Plot",
            episodes = listOf(
                CatalogEpisode(
                    id = "ep1",
                    code = "E1",
                    title = "Pilot",
                    imageUrl = null,
                    streamUrl = null,
                    season = 1,
                    episode = 1
                )
            ),
            seasonCount = 1
        )

        val entity = details.toSeriesDetailEntity(
            playlistId = 3L,
            seriesId = "series-1",
            fetchedAt = 100L,
            expiresAt = 200L
        )
        val restored = entity.toCatalogEnrichedDetails()

        assertEquals("Show", restored.title)
        assertEquals(1, restored.episodes.size)
        assertEquals("Pilot", restored.episodes.first().title)
        assertEquals(1, restored.seasonCount)
    }
}

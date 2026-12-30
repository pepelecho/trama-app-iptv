package com.trama.trama.data.model.playlists

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistCategoryOrderTest {

    @Test
    fun toPlaylistCategories_preservesFirstAppearanceOrder() {
        val items = listOf(
            item(groupTitle = "Deportes"),
            item(groupTitle = "Noticias"),
            item(groupTitle = "Deportes"),
            item(groupTitle = "Cine"),
            item(groupTitle = "Noticias")
        )

        assertEquals(
            listOf("Deportes", "Noticias", "Cine"),
            items.toPlaylistCategories().map { it.categoryName }
        )
    }

    @Test
    fun toSeriesPlaylistCategories_preservesFirstAppearanceOrder() {
        val series = listOf(
            series(groupTitle = "Drama"),
            series(groupTitle = "Infantil"),
            series(groupTitle = "Drama")
        )

        assertEquals(
            listOf("Drama", "Infantil"),
            series.toSeriesPlaylistCategories().map { it.categoryName }
        )
    }

    private fun item(groupTitle: String) = AnalyzedItem(
        name = "Canal",
        type = ContentType.LIVE,
        groupTitle = groupTitle
    )

    private fun series(groupTitle: String) = AnalyzedSeries(
        name = "Serie",
        groupTitle = groupTitle,
        episodes = emptyList()
    )
}

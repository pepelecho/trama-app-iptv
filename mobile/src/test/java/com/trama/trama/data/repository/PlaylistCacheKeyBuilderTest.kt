package com.trama.trama.data.repository

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.PlaylistType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlaylistCacheKeyBuilderTest {

    private fun playlist(
        id: Long,
        revision: Long = 1L,
        selectedCategories: String = "[]"
    ) = PlaylistEntity(
        id = id,
        name = "Test",
        type = PlaylistType.XTREAM,
        createdAt = 0L,
        logoPriority = LogoPriority.PLAYLIST_FIRST,
        catalogContentRevision = revision,
        selectedCategories = selectedCategories
    )

    @Test
    fun sameRevisionAndSelectionProducesStableKey() {
        val playlists = listOf(playlist(id = 1L, revision = 42L, selectedCategories = "vod:1"))
        val first = PlaylistCacheKeyBuilder.build(playlists)
        val second = PlaylistCacheKeyBuilder.build(playlists)
        assertEquals(first, second)
    }

    @Test
    fun revisionChangeInvalidatesKey() {
        val before = listOf(playlist(id = 1L, revision = 10L))
        val after = listOf(playlist(id = 1L, revision = 11L))
        assertNotEquals(
            PlaylistCacheKeyBuilder.build(before),
            PlaylistCacheKeyBuilder.build(after)
        )
    }

    @Test
    fun selectionChangeInvalidatesKey() {
        val before = listOf(playlist(id = 1L, selectedCategories = "a"))
        val after = listOf(playlist(id = 1L, selectedCategories = "b"))
        assertNotEquals(
            PlaylistCacheKeyBuilder.build(before),
            PlaylistCacheKeyBuilder.build(after)
        )
    }
}

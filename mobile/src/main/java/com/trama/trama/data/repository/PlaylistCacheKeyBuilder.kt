package com.trama.trama.data.repository

import com.trama.trama.data.local.entities.PlaylistEntity

object PlaylistCacheKeyBuilder {

    fun build(playlists: Iterable<PlaylistEntity>): Long {
        var cacheKey = 0L
        playlists.forEach { playlist ->
            cacheKey = cacheKey * 31 + playlist.id
            cacheKey = cacheKey * 31 + playlist.catalogContentRevision
            cacheKey = cacheKey * 31 + playlist.selectedCategories.hashCode().toLong()
        }
        return cacheKey
    }
}

package com.trama.trama.data.local.entities

import androidx.room.Entity

@Entity(
    tableName = "series_details",
    primaryKeys = ["playlistId", "seriesId"]
)
data class SeriesDetailEntity(
    val playlistId: Long,
    val seriesId: String,
    val title: String,
    val genre: String?,
    val rating: String?,
    val year: String?,
    val director: String?,
    val cast: String?,
    val plot: String?,
    val backdropUrl: String?,
    /** `youtube_trailer` del panel (id de vídeo de YouTube); null si el panel no lo trae. */
    val youtubeTrailer: String? = null,
    val seasonCount: Int,
    val episodesJson: String,
    val fetchedAt: Long,
    val expiresAt: Long
)

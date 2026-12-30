package com.trama.trama.data.local.entities

import androidx.room.Entity

@Entity(
    tableName = "vod_details",
    primaryKeys = ["playlistId", "streamId"]
)
data class VodDetailEntity(
    val playlistId: Long,
    val streamId: String,
    val title: String,
    val genre: String?,
    val rating: String?,
    val year: String?,
    val duration: String?,
    val director: String?,
    val cast: String?,
    val plot: String?,
    val backdropUrl: String?,
    /** `youtube_trailer` del panel (id de vídeo de YouTube); null si el panel no lo trae. */
    val youtubeTrailer: String? = null,
    val streamUrl: String?,
    val fetchedAt: Long,
    val expiresAt: Long
)

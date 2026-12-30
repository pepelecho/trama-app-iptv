package com.trama.trama.player.model

data class VideoTrack(
    val id: Int,
    val name: String,
    val codec: String?,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val isSelected: Boolean
)

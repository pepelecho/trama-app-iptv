package com.trama.trama.player.model

data class AudioTrack(
    val id: Int,
    val name: String,
    val language: String?,
    val codec: String?,
    val isSelected: Boolean
)

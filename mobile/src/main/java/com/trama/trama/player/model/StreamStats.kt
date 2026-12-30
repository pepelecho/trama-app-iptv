package com.trama.trama.player.model

data class StreamStats(
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val resolution: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 0f,
    val bitrateKbps: Int = 0,
    val bufferPercent: Float = 0f,
    val latencyMs: Long = 0L,
    val isLive: Boolean = false
)

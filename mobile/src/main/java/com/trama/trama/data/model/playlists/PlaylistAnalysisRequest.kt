package com.trama.trama.data.model.playlists

import com.trama.trama.data.local.enums.PlaylistType

data class PlaylistAnalysisRequest(
    val type: PlaylistType,
    val serverUrl: String? = null,
    val username: String? = null,
    val password: String? = null,
    val m3uUrl: String? = null,
    val userAgent: String? = null,
    val includeTv: Boolean = true,
    val includeVod: Boolean = true
)

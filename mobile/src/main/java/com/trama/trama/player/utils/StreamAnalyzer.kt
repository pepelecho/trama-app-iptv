package com.trama.trama.player.utils

import androidx.core.net.toUri
import com.trama.trama.data.local.model.PlaybackBufferMode

/**
 * Perfil de red para LibVLC. Solo usa el esquema de transporte (http/https/udp/rtsp);
 * no infiere el formato del contenido (.ts, m3u8, etc.) porque muchos proveedores IPTV
 * redirigen entre extensiones (p. ej. 104.ts → 302 → playlist.m3u8).
 */
object StreamAnalyzer {

    enum class StreamProtocol {
        HTTP,
        HTTPS,
        UDP,
        RTSP,
        OTHER
    }

    data class StreamProfile(
        val protocol: StreamProtocol,
        val networkCachingMs: Int,
        val liveCachingMs: Int,
        val fileCachingMs: Int,
        val useRtspTcp: Boolean = false
    )

    fun analyze(
        url: String,
        isLive: Boolean = false,
        bufferMode: PlaybackBufferMode = PlaybackBufferMode.DEFAULT
    ): StreamProfile {
        val protocol = detectProtocol(url.trim().lowercase())
        val base = baseProfile(protocol)
        return scaleProfile(base, isLive, bufferMode)
    }

    fun refererForUrl(videoUrl: String?): String? {
        if (videoUrl.isNullOrBlank()) return null
        val uri = videoUrl.toUri()
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        val port = uri.port
        return if (port != -1) "$scheme://$host:$port/" else "$scheme://$host/"
    }

    private fun baseProfile(protocol: StreamProtocol): StreamProfile = when (protocol) {
        StreamProtocol.UDP -> StreamProfile(
            protocol = protocol,
            networkCachingMs = 500,
            liveCachingMs = 500,
            fileCachingMs = 500
        )

        StreamProtocol.RTSP -> StreamProfile(
            protocol = protocol,
            networkCachingMs = 1000,
            liveCachingMs = 1000,
            fileCachingMs = 1000,
            useRtspTcp = true
        )

        StreamProtocol.HTTPS -> StreamProfile(
            protocol = protocol,
            networkCachingMs = 1500,
            liveCachingMs = 1500,
            fileCachingMs = 1500
        )

        StreamProtocol.HTTP -> StreamProfile(
            protocol = protocol,
            networkCachingMs = 1000,
            liveCachingMs = 1000,
            fileCachingMs = 1000
        )

        StreamProtocol.OTHER -> StreamProfile(
            protocol = protocol,
            networkCachingMs = 1500,
            liveCachingMs = 1500,
            fileCachingMs = 1500
        )
    }

    private fun scaleProfile(
        base: StreamProfile,
        isLive: Boolean,
        bufferMode: PlaybackBufferMode
    ): StreamProfile {
        // Valores heredados del perfil original (instant / balanced / stable) que funcionaba con LibVLC.
        val (networkMs, liveMs, fileMs) = when (bufferMode) {
            PlaybackBufferMode.NONE -> if (isLive) {
                Triple(200, 200, 200)
            } else {
                Triple(400, 300, 400)
            }

            PlaybackBufferMode.SMALL -> if (isLive) {
                Triple(300, 300, 300)
            } else {
                Triple(800, 600, 800)
            }

            PlaybackBufferMode.MEDIUM -> if (isLive) {
                // FASE C: Buffer adaptativo para live TV
                // Anterior: 500ms (lento pero estable)
                // Intento agresivo: 200ms (demasiado: audio/vídeo desincronizado)
                // Nuevo: 400ms (balanceado: rápido + estable)
                // Algunos canales como Cuatro necesitan más buffer
                // Otros reproductores: 1000ms (pero usan ExoPlayer)
                Triple(400, 400, 350)
            } else {
                // Non-live: mantener conservador
                Triple(1000, 700, 1000)
            }

            PlaybackBufferMode.LARGE -> if (isLive) {
                Triple(1200, 1200, 900)
            } else {
                Triple(2000, 1500, 2000)
            }

            PlaybackBufferMode.VERY_LARGE -> if (isLive) {
                Triple(1800, 1800, 1400)
            } else {
                Triple(2800, 2200, 2800)
            }
        }

        val protocolFloor = when (base.protocol) {
            StreamProtocol.UDP -> 200
            StreamProtocol.RTSP -> 400
            else -> 250
        }

        return base.copy(
            networkCachingMs = networkMs.coerceAtLeast(protocolFloor),
            liveCachingMs = liveMs.coerceAtLeast(protocolFloor),
            fileCachingMs = fileMs.coerceAtLeast(protocolFloor),
            useRtspTcp = base.useRtspTcp
        )
    }

    private fun detectProtocol(url: String): StreamProtocol = when {
        url.startsWith("udp://") || url.startsWith("udp@") -> StreamProtocol.UDP
        url.startsWith("rtsp://") || url.startsWith("rtsp@") -> StreamProtocol.RTSP
        url.startsWith("https://") -> StreamProtocol.HTTPS
        url.startsWith("http://") -> StreamProtocol.HTTP
        else -> StreamProtocol.OTHER
    }
}

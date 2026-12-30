package com.trama.trama.player.vlc

import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.utils.StreamAnalyzer
import org.videolan.libvlc.MediaPlayer

internal object VlcDiagnostics {

    private const val TAG = "VlcPlayer"

    fun logEvent(type: Int, extra: String = "") {
        val suffix = if (extra.isBlank()) "" else " | $extra"
        TramaLog.d(TAG, "event=${eventName(type)}$suffix")
    }

    fun logTracks(player: MediaPlayer) {
        val videoTracks = player.videoTracks
            ?.joinToString { "${it.id}:${it.name}" }
            .orEmpty()
            .ifBlank { "none" }
        val audioTracks = player.audioTracks
            ?.joinToString { "${it.id}:${it.name}" }
            .orEmpty()
            .ifBlank { "none" }
        val currentVideo = player.currentVideoTrack?.let { track ->
            "${track.codec} ${track.width}x${track.height}"
        } ?: "none"
        val voutAttached = runCatching { player.vlcVout.areViewsAttached() }.getOrDefault(false)
        TramaLog.d(
            TAG,
            "tracks video=[$videoTracks] current=[$currentVideo] audio=[$audioTracks] " +
                "voutAttached=$voutAttached videoTrackId=${player.videoTrack}"
        )
    }

    fun logDecoderMode(
        softwareVideo: Boolean,
        softwareAudio: Boolean,
        textureView: Boolean
    ) {
        TramaLog.d(
            TAG,
            "decoderMode video=${if (softwareVideo) "software" else "hardware"} " +
                "audio=${if (softwareAudio) "software" else "hardware"} " +
                "surface=${if (textureView) "TextureView" else "SurfaceView"}"
        )
    }

    fun logHttpConfig(userAgent: String, referer: String?) {
        TramaLog.d(TAG, "http userAgent=${userAgent.take(48)} referer=$referer")
    }

    fun logStreamProfile(profile: StreamAnalyzer.StreamProfile) {
        TramaLog.d(
            TAG,
            "stream protocol=${profile.protocol} cache=${profile.networkCachingMs}ms " +
                "demux=auto"
        )
    }

    private fun eventName(type: Int): String = when (type) {
        MediaPlayer.Event.Opening -> "Opening"
        MediaPlayer.Event.Buffering -> "Buffering"
        MediaPlayer.Event.Playing -> "Playing"
        MediaPlayer.Event.Paused -> "Paused"
        MediaPlayer.Event.Stopped -> "Stopped"
        MediaPlayer.Event.EndReached -> "EndReached"
        MediaPlayer.Event.EncounteredError -> "EncounteredError"
        MediaPlayer.Event.TimeChanged -> "TimeChanged"
        MediaPlayer.Event.PositionChanged -> "PositionChanged"
        MediaPlayer.Event.Vout -> "Vout"
        MediaPlayer.Event.ESAdded -> "ESAdded"
        MediaPlayer.Event.ESDeleted -> "ESDeleted"
        MediaPlayer.Event.ESSelected -> "ESSelected"
        MediaPlayer.Event.MediaChanged -> "MediaChanged"
        else -> "Unknown($type)"
    }
}

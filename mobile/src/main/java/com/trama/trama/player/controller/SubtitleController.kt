package com.trama.trama.player.controller

import com.trama.trama.player.core.PlayerEngine

class SubtitleController(private val engine: PlayerEngine) {

    fun selectTrack(trackId: Int) {
        engine.selectSubtitleTrack(trackId)
    }

    fun disable() {
        engine.disableSubtitles()
    }
}

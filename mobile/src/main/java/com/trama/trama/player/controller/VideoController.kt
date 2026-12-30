package com.trama.trama.player.controller

import com.trama.trama.player.core.PlayerEngine

class VideoController(private val engine: PlayerEngine) {

    fun selectTrack(trackId: Int) {
        engine.selectVideoTrack(trackId)
    }
}

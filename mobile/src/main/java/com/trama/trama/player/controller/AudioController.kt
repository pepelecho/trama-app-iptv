package com.trama.trama.player.controller

import com.trama.trama.player.core.PlayerEngine

class AudioController(private val engine: PlayerEngine) {

    fun selectTrack(trackId: Int) {
        engine.selectAudioTrack(trackId)
    }

    fun disable() {
        engine.disableAudio()
    }
}

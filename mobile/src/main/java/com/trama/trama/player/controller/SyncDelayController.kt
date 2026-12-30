package com.trama.trama.player.controller

import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.core.PlayerEngine
import com.trama.trama.player.model.PlaybackSyncDelay

class SyncDelayController(private val engine: PlayerEngine) {

    fun getAudioDelayMs(): Long = engine.getAudioDelayMs()

    fun setAudioDelayMs(delayMs: Long) {
        val v = PlaybackSyncDelay.coerceDelayMs(delayMs)
        TramaLog.d("SyncDelay", "SUB3_SYNC setAudioDelayMs in=$delayMs coerced=$v engine=${engine.javaClass.simpleName}") // SUB-3 DIAG
        engine.setAudioDelayMs(v)
    }

    fun getSubtitleDelayMs(): Long = engine.getSubtitleDelayMs()

    fun setSubtitleDelayMs(delayMs: Long) {
        val v = PlaybackSyncDelay.coerceDelayMs(delayMs)
        TramaLog.d("SyncDelay", "SUB3_SYNC setSubtitleDelayMs in=$delayMs coerced=$v engine=${engine.javaClass.simpleName}") // SUB-3 DIAG
        engine.setSubtitleDelayMs(v)
        TramaLog.d("SyncDelay", "SUB3_SYNC readback engine.getSubtitleDelayMs=${engine.getSubtitleDelayMs()}") // SUB-3 DIAG
    }
}

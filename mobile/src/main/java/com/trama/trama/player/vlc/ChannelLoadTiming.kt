package com.trama.trama.player.vlc

import android.os.SystemClock
import android.util.Log

/**
 * Instrumentación de tiempos de carga de canal.
 * Filtrar: adb logcat -s ChannelLoad:I
 *
 * Captura eventos para análisis:
 * T0 = selección del canal
 * T1 = startPlaybackRequest
 * T2 = setMedia
 * T3 = MediaPlayer.play
 * T4 = OPENING
 * T5 = BUFFERING
 * T6 = PLAYING
 * T7 = VOUT (primer frame)
 */
object ChannelLoadTiming {

    private const val TAG = "ChannelLoad"

    @Volatile
    private var generation = 0

    @Volatile
    private var t0_channel_requested = 0L

    @Volatile
    private var t1_start_playback = 0L

    @Volatile
    private var t2_set_media = 0L

    @Volatile
    private var t3_play = 0L

    @Volatile
    private var t4_opening = 0L

    @Volatile
    private var t5_buffering = 0L

    @Volatile
    private var t6_playing = 0L

    @Volatile
    private var t7_vout = 0L

    @Volatile
    private var title = ""

    @Volatile
    private var playingLogged = false

    @Volatile
    private var voutLogged = false

    @Volatile
    private var fastZap = false

    fun onChannelRequested(channelTitle: String) {
        val gen = ++generation
        t0_channel_requested = SystemClock.elapsedRealtime()
        title = channelTitle
        playingLogged = false
        voutLogged = false
        fastZap = false
        Log.i(TAG, "T0_CHANNEL_REQUESTED gen=$gen title='$channelTitle'")
    }

    fun onStartPlaybackRequest() {
        if (t0_channel_requested == 0L) return
        t1_start_playback = SystemClock.elapsedRealtime()
        val delta = t1_start_playback - t0_channel_requested
        Log.i(TAG, "T1_START_PLAYBACK gen=$generation delta_from_selection=${delta}ms")
    }

    fun onSetMediaStart() {
        if (t0_channel_requested == 0L) return
        t2_set_media = SystemClock.elapsedRealtime()
        val delta = t2_set_media - t1_start_playback
        Log.i(TAG, "T2_SET_MEDIA_START gen=$generation delta_from_startPlayback=${delta}ms")
    }

    fun onSetMediaEnd(isFastZap: Boolean, playerRecreated: Boolean) {
        if (t0_channel_requested == 0L) return
        fastZap = isFastZap
        val elapsed = SystemClock.elapsedRealtime() - t2_set_media
        Log.i(TAG, "T2_SET_MEDIA_END gen=$generation duration=${elapsed}ms fastZap=$isFastZap recreated=$playerRecreated")
    }

    fun onMediaPlayerPlay() {
        if (t0_channel_requested == 0L) return
        t3_play = SystemClock.elapsedRealtime()
        val delta = t3_play - t2_set_media
        Log.i(TAG, "T3_PLAYER_PLAY gen=$generation delta_from_setMedia=${delta}ms")
    }

    fun onOpening() {
        if (t0_channel_requested == 0L) return
        t4_opening = SystemClock.elapsedRealtime()
        val delta = t4_opening - t3_play
        Log.i(TAG, "T4_OPENING gen=$generation delta_from_play=${delta}ms")
    }

    fun onBufferingStart(percent: Float) {
        if (t0_channel_requested == 0L || t5_buffering != 0L) return
        t5_buffering = SystemClock.elapsedRealtime()
        val delta = t5_buffering - t3_play
        Log.i(TAG, "T5_BUFFERING_START gen=$generation delta_from_play=${delta}ms percent=${percent}%")
    }

    fun onPlaying() {
        if (t0_channel_requested == 0L || playingLogged) return
        playingLogged = true
        t6_playing = SystemClock.elapsedRealtime()
        val delta = t6_playing - t3_play
        Log.i(TAG, "T6_PLAYING gen=$generation delta_from_play=${delta}ms")
    }

    fun onVout(count: Int) {
        if (t0_channel_requested == 0L || count <= 0 || voutLogged) return
        voutLogged = true
        t7_vout = SystemClock.elapsedRealtime()
        val delta_from_play = t7_vout - t3_play
        val delta_from_selection = t7_vout - t0_channel_requested
        val delta_from_playing = if (t6_playing > 0) t7_vout - t6_playing else -1

        Log.i(TAG, "T7_VOUT gen=$generation delta_from_play=${delta_from_play}ms delta_from_playing=${delta_from_playing}ms")
        logSummary(delta_from_selection)
    }

    private fun logSummary(selection_to_vout: Long) {
        val play_to_opening = if (t4_opening > 0) t4_opening - t3_play else -1
        val play_to_buffering = if (t5_buffering > 0) t5_buffering - t3_play else -1
        val play_to_playing = if (t6_playing > 0) t6_playing - t3_play else -1
        val play_to_vout = if (t7_vout > 0) t7_vout - t3_play else -1

        Log.i(TAG, "")
        Log.i(TAG, "═══════════════════════════════════════════════════════════════")
        Log.i(TAG, "SUMMARY gen=$generation title='$title'")
        Log.i(TAG, "───────────────────────────────────────────────────────────────")
        Log.i(TAG, "TIMING (ms):")
        Log.i(TAG, "  play → opening    = ${if (play_to_opening > 0) play_to_opening else "N/A"}")
        Log.i(TAG, "  play → buffering  = ${if (play_to_buffering > 0) play_to_buffering else "N/A"}")
        Log.i(TAG, "  play → playing    = ${if (play_to_playing > 0) play_to_playing else "N/A"}")
        Log.i(TAG, "  play → vout       = ${if (play_to_vout > 0) play_to_vout else "N/A"}")
        Log.i(TAG, "  selection → vout  = $selection_to_vout")
        Log.i(TAG, "───────────────────────────────────────────────────────────────")
        Log.i(TAG, "TYPE: fastZap=$fastZap")
        Log.i(TAG, "═══════════════════════════════════════════════════════════════")
        Log.i(TAG, "")
    }

    fun onLoaderShown() {
        if (t0_channel_requested == 0L) return
        val elapsed = SystemClock.elapsedRealtime() - t0_channel_requested
        Log.i(TAG, "UI_LOADER_SHOWN gen=$generation title='$title' elapsed=$elapsed ms")
    }

    fun onLoaderSkipped(reason: String) {
        if (t0_channel_requested == 0L) return
        val elapsed = SystemClock.elapsedRealtime() - t0_channel_requested
        Log.i(TAG, "UI_LOADER_SKIPPED gen=$generation title='$title' reason=$reason elapsed=$elapsed ms")
    }
}

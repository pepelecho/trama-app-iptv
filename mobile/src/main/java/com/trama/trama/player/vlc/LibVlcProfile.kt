package com.trama.trama.player.vlc

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine

/**
 * Perfil de reproducción fijo equivalente a la antigua opción «FFmpeg» del selector.
 *
 * En runtime siempre se usa LibVLC; este objeto conserva el comportamiento exacto
 * que tenía el motor cuando el usuario elegía FFmpeg (no Automático / LibVLC del selector).
 */
object LibVlcProfile {

    /** Antes de existir el ajuste en UI, el zapping rápido estaba siempre activo con este perfil. */
    fun liveFastZapEnabled(): Boolean = true

    /** FFmpeg no aplicaba remapeos de buffer propios de «Automático». */
    fun bufferMode(config: AppConfig): PlaybackBufferMode = config.playbackBufferMode

    /** FFmpeg no forzaba SurfaceView; respetaba el motor de renderizado configurado. */
    fun renderEngine(config: AppConfig): VideoRenderEngine = config.videoRenderEngine

    fun decoderMode(config: AppConfig): VideoDecoderMode = config.videoDecoderMode

    fun audioDecoderMode(config: AppConfig): AudioDecoderMode = config.audioDecoderMode
}

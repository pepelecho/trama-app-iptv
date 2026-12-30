package com.trama.trama.player.core

import android.graphics.Bitmap
import android.view.SurfaceView
import com.trama.trama.player.model.AspectRatioMode
import org.videolan.libvlc.util.VLCVideoLayout

interface PlayerEngine {

    /**
     * `true` si este motor pinta el vídeo en la [VLCVideoLayout] de LibVLC (vía [attachVideoLayout]);
     * `false` si usa una [SurfaceView] propia (vía [attachVideoSurface]). Lo consulta la UI para
     * decidir qué vista mostrar y adjuntar. Por defecto `true` — solo
     * [com.trama.trama.player.iptv.IptvPlaybackEngine] (Media3) lo pone a `false`.
     */
    val usesVlcVideoLayout: Boolean get() = true

    /**
     * Adjunta la superficie de vídeo de LibVLC. Cuerpo por defecto vacío: solo lo implementa
     * [com.trama.trama.player.vlc.VlcEngine]. Un motor con otra superficie (p. ej.
     * [com.trama.trama.player.iptv.IptvPlaybackEngine], Media3) no necesita depender del tipo de
     * vista de LibVLC. No cambia el comportamiento de LibVLC: `VlcEngine` sobrescribe este método.
     */
    fun attachVideoLayout(layout: VLCVideoLayout) {}

    /** Cuerpo por defecto vacío. Solo lo implementa [com.trama.trama.player.vlc.VlcEngine]. */
    fun detachVideoLayout() {}

    /**
     * Adjunta una [SurfaceView] genérica como salida de vídeo. Cuerpo por defecto vacío: solo lo
     * implementa [com.trama.trama.player.iptv.IptvPlaybackEngine] (Media3). `VlcEngine` NO lo
     * sobrescribe → LibVLC sigue usando exclusivamente [attachVideoLayout], sin cambios.
     */
    fun attachVideoSurface(surfaceView: SurfaceView) {}

    /** Cuerpo por defecto vacío. Solo lo implementa [com.trama.trama.player.iptv.IptvPlaybackEngine]. */
    fun detachVideoSurface() {}

    /**
     * SUB-1: adjunta (o quita, con `null`) la vista donde el motor Media3 pinta los subtítulos
     * (`androidx.media3.ui.SubtitleView`). Cuerpo por defecto vacío: solo lo implementa
     * [com.trama.trama.player.iptv.IptvPlaybackEngine]. LibVLC renderiza sus propios subtítulos en
     * su superficie y **no** usa esto — `VlcEngine` no lo sobrescribe.
     */
    fun attachSubtitleOutput(view: android.view.View?) {}

    /**
     * Pre-inicializa LibVLC y MediaPlayer para acelerar el primer setMedia() + play().
     * No requiere URL válida - es solo para calentar el motor.
     */
    fun warmup(url: String)

    /**
     * Pre-prepara un canal en background sin reproducirlo.
     * Permite que futuros cambios de canal sean más rápidos.
     * No bloquea el thread llamador.
     */
    fun prepareMediaInBackground(request: MediaRequest)

    fun setMedia(request: MediaRequest, url: String)

    fun play()

    fun pause()

    fun stop()

    /**
     * Detiene la reproducción y libera por completo el reproductor nativo y su
     * conexión de red (equivalente a [release] pero sin destruir listeners ni
     * el propio motor), dejándolo listo para volver a reproducir con [setMedia]
     * + [play].
     */
    fun hardStop()

    fun seek(positionMs: Long)

    fun getPositionMs(): Long

    fun getDurationMs(): Long

    fun setVolume(volume: Int)

    fun getVolume(): Int

    fun setPlaybackSpeed(speed: Float)

    fun setAspectRatio(mode: AspectRatioMode)

    fun selectAudioTrack(trackId: Int)

    fun selectVideoTrack(trackId: Int)

    fun selectSubtitleTrack(trackId: Int)

    fun disableAudio()

    fun disableSubtitles()

    fun getAudioDelayMs(): Long

    fun setAudioDelayMs(delayMs: Long)

    fun getSubtitleDelayMs(): Long

    fun setSubtitleDelayMs(delayMs: Long)

    fun takeSnapshot(): Bitmap?

    fun getState(): PlaybackState

    fun isPlaying(): Boolean

    fun addListener(listener: PlayerEventListener)

    fun removeListener(listener: PlayerEventListener)

    fun release()
}

fun interface PlayerEventListener {
    fun onPlayerEvent(event: PlayerEvent)
}

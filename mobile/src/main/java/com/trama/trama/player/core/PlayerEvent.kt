package com.trama.trama.player.core

import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.StreamStats
import com.trama.trama.player.model.SubtitleTrack
import com.trama.trama.player.model.VideoTrack

sealed class PlayerEvent {

    data class StateChanged(val state: PlaybackState) : PlayerEvent()

    data class Buffering(val percent: Float) : PlayerEvent()

    /**
     * @param openFailure el canal falló ANTES de llegar a reproducirse (el motor no pudo
     * abrir el stream) — típicamente el panel IPTV rechazó la conexión (HTTP 407/502) porque
     * aún no ha liberado la plaza del canal anterior. Se reintenta con un backoff propio,
     * más largo que el de un corte de red normal (ver `PlayerManager.handleOpenFailure`).
     */
    data class Error(
        val message: String,
        val cause: Throwable? = null,
        val openFailure: Boolean = false
    ) : PlayerEvent()

    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : PlayerEvent()

    data class MediaChanged(val title: String?) : PlayerEvent()

    data class StatsUpdated(val stats: StreamStats) : PlayerEvent()

    data class TracksChanged(
        val videoTracks: List<VideoTrack>,
        val audioTracks: List<AudioTrack>,
        val subtitleTracks: List<SubtitleTrack>
    ) : PlayerEvent()

    /** El motor ha cambiado a software tras fallar hardware en este canal. */
    data class DecoderFallback(val channelTitle: String?) : PlayerEvent()

    /** Hay salida de vídeo (Vout). Solo para UI de presentación en zap. */
    data class VideoOutput(val count: Int) : PlayerEvent()

    /**
     * El motor ha renderizado el **primer frame VÁLIDO** del stream actual (no antes: no es
     * `STATE_READY` ni "tamaño de vídeo conocido"). Señal para que la UI revele el vídeo tras la
     * transición de zapping (ver `media3ZapBlackout` en `PlayerActivity`).
     */
    object FirstFrameRendered : PlayerEvent()

    /**
     * El motor no puede recuperar el vídeo reusando la `Surface` actual: la `BufferQueue` de la
     * `SurfaceView` está envenenada por códecs huérfanos de zaps anteriores
     * (`BufferQueueProducer: connect: already connected (cur=2 ...)` -> `DECODER_INIT_FAILED`
     * con `format_supported=YES` en canales que funcionan). Recrear el `ExoPlayer` no basta —
     * las conexiones huérfanas pertenecen a la `SurfaceView`, no al player. La UI debe
     * **destruir y recrear su `SurfaceView`** (lo que hace "salir y volver a entrar"); al
     * re-adjuntarla el motor recarga el canal actual automáticamente.
     */
    object RecreateVideoOutput : PlayerEvent()

    /**
     * AUDITORÍA 2026-09-13 — recuperación LIGERA de `HW_NO_FRAME_PROGRESS` con HARDWARE forzado
     * (decoder de vídeo hardware congelado en mitad de la reproducción, no un fallo de
     * inicialización). A diferencia de [RecreateVideoOutput], la UI debe recrear su `SurfaceView`
     * y reconectarla, pero el motor **no** recarga el canal: no libera el `ExoPlayer`, no
     * reconstruye el `MediaSource`, no abre una conexión nueva. Solo reasigna la salida de vídeo
     * del mismo `ExoPlayer` (`setVideoSurfaceView`), esperando que Media3 haga
     * `MediaCodec.setOutputSurface()` in-place sobre el decoder ya vivo.
     */
    object RefreshVideoSurface : PlayerEvent()
}

package com.trama.trama.player.vlc

import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEvent
import org.videolan.libvlc.MediaPlayer

internal class VlcEventListener(
    private val dispatch: (PlayerEvent) -> Unit,
    private val updateState: (PlaybackState) -> Unit,
    private val onVout: (Int) -> Unit,
    private val onPlaying: () -> Unit,
    private val onEsChanged: () -> Unit,
    private val onEncounteredError: () -> Boolean = { false },
    private val onEndReached: () -> Boolean = { false }
) : MediaPlayer.EventListener {

    private var playbackActive = false
    private var bufferingLogged = false
    // ¿el media actual llegó ALGUNA vez a Playing? Si un EncounteredError ocurre sin haber
    // reproducido nunca, es un fallo de APERTURA (el panel rechazó la conexión, 407/502), no
    // un corte de una reproducción en marcha — se reintenta distinto (ver PlayerManager).
    private var everReachedPlaying = false

    fun reset() {
        playbackActive = false
        bufferingLogged = false
        everReachedPlaying = false
    }

    override fun onEvent(event: MediaPlayer.Event) {
        VlcDiagnostics.logEvent(
            type = event.type,
            extra = when (event.type) {
                MediaPlayer.Event.Buffering -> "percent=${event.buffering}"
                MediaPlayer.Event.Vout -> "count=${event.voutCount}"
                else -> ""
            }
        )

        when (event.type) {
            MediaPlayer.Event.Opening -> {
                playbackActive = false
                ChannelLoadTiming.onOpening()
                updateState(PlaybackState.OPENING)
                dispatch(PlayerEvent.StateChanged(PlaybackState.OPENING))
            }

            MediaPlayer.Event.Buffering -> {
                val percent = event.buffering.coerceIn(0f, 100f)
                if (!bufferingLogged && percent > 0f) {
                    bufferingLogged = true
                    ChannelLoadTiming.onBufferingStart(percent)
                }
                dispatch(PlayerEvent.Buffering(percent))
                if (!playbackActive || percent < 100f) {
                    if (percent < 100f) {
                        updateState(PlaybackState.BUFFERING)
                        dispatch(PlayerEvent.StateChanged(PlaybackState.BUFFERING))
                    }
                }
            }

            MediaPlayer.Event.Playing -> {
                playbackActive = true
                everReachedPlaying = true
                ChannelLoadTiming.onPlaying()
                updateState(PlaybackState.PLAYING)
                dispatch(PlayerEvent.StateChanged(PlaybackState.PLAYING))
                onPlaying()
            }

            MediaPlayer.Event.Paused -> {
                updateState(PlaybackState.PAUSED)
                dispatch(PlayerEvent.StateChanged(PlaybackState.PAUSED))
            }

            MediaPlayer.Event.Stopped -> {
                playbackActive = false
                updateState(PlaybackState.STOPPED)
                dispatch(PlayerEvent.StateChanged(PlaybackState.STOPPED))
            }

            MediaPlayer.Event.EndReached -> {
                playbackActive = false
                if (onEndReached()) return
                updateState(PlaybackState.ENDED)
                dispatch(PlayerEvent.StateChanged(PlaybackState.ENDED))
            }

            MediaPlayer.Event.EncounteredError -> {
                playbackActive = false
                if (onEncounteredError()) return
                updateState(PlaybackState.ERROR)
                // IMPORTANTE: no despachar StateChanged(ERROR) aquí directamente.
                // PlayerEvent.Error es interceptado por PlayerManager, que decide el
                // estado visible para la UI: RECONNECTING mientras reintenta (loader
                // inmediato) y solo ERROR si se agotan los reintentos. Despachar ERROR
                // aquí sobrescribía ese RECONNECTING justo después de mostrarse,
                // apagando el loader en el mismo instante en que aparecía.
                dispatch(
                    PlayerEvent.Error(
                        message = "Error de reproducción VLC",
                        cause = null,
                        openFailure = !everReachedPlaying
                    )
                )
            }

            MediaPlayer.Event.Vout -> {
                ChannelLoadTiming.onVout(event.voutCount)  // REGISTRAR PRIMERO
                onVout(event.voutCount)
            }

            MediaPlayer.Event.ESAdded,
            MediaPlayer.Event.ESDeleted,
            MediaPlayer.Event.ESSelected -> onEsChanged()
        }
    }
}

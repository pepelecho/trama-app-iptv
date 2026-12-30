package com.trama.trama.player.iptv

import com.trama.trama.core.util.TramaLog

/**
 * **Watchdog de progreso del stream (reconexión IPTV live).**
 *
 * Máquina de estados pura (sin Android, sin Media3) que recibe una [Sample] periódica del
 * reproductor y detecta un **canal live que ha dejado de reproducirse sin que llegue
 * necesariamente un `onPlayerError`** — el caso que un `Player.Listener` normal no cubre:
 *
 *  1. [Reason.NO_PROGRESS] — player en READY + el usuario quiere reproducir + ya hubo primer
 *     frame, pero `currentPosition` **y** `bufferedPosition` llevan [Thresholds.noProgressWindowMs]
 *     sin avanzar. El servidor dejó de enviar datos y el buffer se agotó, pero el socket sigue
 *     "vivo" para OkHttp, así que no salta ningún timeout.
 *  2. [Reason.STUCK_BUFFERING] — player en BUFFERING de forma continua durante
 *     [Thresholds.stuckBufferingWindowMs] con el usuario queriendo reproducir y **sin que el
 *     buffer crezca**. (Un BUFFERING con el buffer creciendo es descarga lenta normal, no un fallo.)
 *  3. [Reason.UNEXPECTED_IDLE] — el player cae a IDLE **o ENDED** mientras el usuario quiere
 *     reproducir y ya había reproducción en marcha (no es un stop del usuario ni el arranque).
 *     `ENDED` en live = el proveedor sirvió el `.ts` con `Content-Length` finito y ExoPlayer lo
 *     trató como VOD; un canal live nunca termina de verdad. Se marca ya. (Normalmente lo caza
 *     antes [com.trama.trama.player.iptv.IptvPlaybackEngine] en el propio `Player.Listener`;
 *     esto es la red de seguridad.)
 *
 * **Diferencias con [com.trama.trama.player.iptv.video.VideoDecoderWatchdog]:** aquel vigila el
 * *decoder de vídeo hardware* (0 frames, flood de errores de códec) y actúa reseleccionando
 * decoder. Este vigila el *stream entero* (llegan o no datos) y actúa reconstruyendo la
 * reproducción del mismo canal. Es independiente del decoder: funciona igual con MediaCodec
 * HW/SW y con FFmpeg.
 *
 * **Ámbito:** solo live (`isLive == true && isCatchup == false`). En catch-up/VOD el watchdog
 * queda [Verdict.INACTIVE] — un seek de catch-up detiene legítimamente el avance de posición
 * mientras se reconstruye la URL, y ahí la recuperación es "volver a la posición", no "volver al
 * live edge".
 *
 * Emite [onStalled] **una sola vez**; quien lo posee ([IptvPlaybackEngine]) hace la reconexión y
 * llama a [reset] al reintentar.
 */
class StreamStallWatchdog(
    private val thresholds: Thresholds = Thresholds(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /** Fase del reproductor, mapeada desde `Player.STATE_*` por el llamante. */
    enum class PlayerPhase { IDLE, BUFFERING, READY, ENDED }

    data class Sample(
        val phase: PlayerPhase,
        /** El usuario quiere reproducir (`player.playWhenReady`). Con `false` (pausa) no se acumula stall. */
        val playWhenReady: Boolean,
        /** El stream actual es live y NO catch-up. Si es `false`, el watchdog no evalúa. */
        val isLiveNonCatchup: Boolean,
        /** Ya se renderizó al menos un frame (o, sin vídeo, ya empezó a sonar el audio). */
        val startedPlayback: Boolean,
        /** `player.currentPosition`. */
        val positionMs: Long,
        /** `player.bufferedPosition` (o `currentPosition + totalBufferedDuration`). */
        val bufferedPositionMs: Long,
        /** ms desde el último `setMedia`/`prepare` (periodo de gracia de arranque). */
        val sinceMediaMs: Long,
        /** `true` mientras hay un seek en curso o recién lanzado (no acumular stall). */
        val seeking: Boolean,
    )

    enum class Reason { NO_PROGRESS, STUCK_BUFFERING, UNEXPECTED_IDLE }

    data class Stall(val reason: Reason, val detail: String)

    enum class Verdict { INACTIVE, HEALTHY, WATCHING, STALLED }

    data class Thresholds(
        /**
         * READY + playing + primer frame hecho, pero posición Y buffer congelados esta ventana →
         * stream muerto. 4 s: recuperación rápida. Un hipo real de red o rebufferización
         * normal mantiene el buffer decreciendo/goteando, no ambos relojes clavados 4 s.
         */
        val noProgressWindowMs: Long = 4_000L,

        /** BUFFERING continuo sin que el buffer crezca durante esta ventana → stream muerto.
         *  3,5 s: por debajo del `readTimeout` de directo (5 s), así reconstruimos antes de que el
         *  `read` llegue siquiera a dar `SocketTimeout`. */
        val stuckBufferingWindowMs: Long = 3_500L,

        /** Avance mínimo (ms) de posición/buffer entre muestras para considerar que "hay progreso". */
        val progressEpsilonMs: Long = 300L,

        /**
         * Gracia tras `setMedia`: durante este tiempo no se evalúa NO_PROGRESS/STUCK_BUFFERING
         * (abrir un canal lento no es un stall). UNEXPECTED_IDLE sí se evalúa siempre.
         */
        val startupGraceMs: Long = 10_000L,
    )

    var onStalled: ((Stall) -> Unit)? = null

    private var lastPositionMs = -1L
    private var lastPositionChangeAtMs = 0L
    private var lastBufferedMs = -1L
    private var lastBufferedChangeAtMs = 0L
    private var bufferingSinceMs = 0L
    private var sawActivePlayback = false
    private var stalledEmitted = false
    private var lastVerdict = Verdict.INACTIVE

    /** Reinicia todo. Llamar al empezar un stream nuevo o tras lanzar una reconexión. */
    fun reset() {
        lastPositionMs = -1L
        lastPositionChangeAtMs = 0L
        lastBufferedMs = -1L
        lastBufferedChangeAtMs = 0L
        bufferingSinceMs = 0L
        sawActivePlayback = false
        stalledEmitted = false
        lastVerdict = Verdict.INACTIVE
    }

    fun currentVerdict(): Verdict = lastVerdict

    fun onSample(s: Sample): Verdict {
        val now = clock()

        if (!s.isLiveNonCatchup) {
            return set(Verdict.INACTIVE)
        }
        if (stalledEmitted) return set(Verdict.STALLED)

        // --- Regla 3: IDLE o ENDED inesperado (siempre se evalúa, sin gracia) ---
        // ENDED en live = stream finito del proveedor tratado como VOD; el canal no ha terminado.
        if (s.phase == PlayerPhase.IDLE || s.phase == PlayerPhase.ENDED) {
            return if (s.playWhenReady && sawActivePlayback) {
                fire(
                    Reason.UNEXPECTED_IDLE,
                    "player en ${s.phase} con playWhenReady tras haber reproducido"
                )
            } else {
                // IDLE/ENDED por stop del usuario / arranque: inactivo, reancla relojes.
                anchorClocks(now)
                set(Verdict.INACTIVE)
            }
        }

        // Pausa o seek → no acumular; reancla relojes y marca sano.
        if (!s.playWhenReady || s.seeking) {
            anchorClocks(now)
            bufferingSinceMs = 0L
            return set(Verdict.HEALTHY)
        }

        // Trackers de progreso.
        if (lastPositionMs < 0L || kotlin.math.abs(s.positionMs - lastPositionMs) > thresholds.progressEpsilonMs) {
            lastPositionMs = s.positionMs
            lastPositionChangeAtMs = now
        }
        if (lastBufferedMs < 0L || s.bufferedPositionMs - lastBufferedMs > thresholds.progressEpsilonMs) {
            lastBufferedMs = s.bufferedPositionMs
            lastBufferedChangeAtMs = now
        }
        if (s.startedPlayback && s.phase == PlayerPhase.READY) sawActivePlayback = true

        // Gracia de arranque: no evaluar stalls "blandos" mientras el canal aún abre.
        if (s.sinceMediaMs < thresholds.startupGraceMs && !sawActivePlayback) {
            return set(Verdict.WATCHING)
        }

        // --- Regla 1: sin progreso de posición NI de buffer (READY) ---
        if (s.phase == PlayerPhase.READY && s.startedPlayback) {
            val posFrozen = now - lastPositionChangeAtMs
            val bufFrozen = now - lastBufferedChangeAtMs
            if (posFrozen >= thresholds.noProgressWindowMs && bufFrozen >= thresholds.noProgressWindowMs) {
                return fire(
                    Reason.NO_PROGRESS,
                    "posición y buffer congelados ${posFrozen}ms (pos=${s.positionMs}ms buffered=${s.bufferedPositionMs}ms)"
                )
            }
        }

        // --- Regla 2: BUFFERING atascado sin que crezca el buffer ---
        if (s.phase == PlayerPhase.BUFFERING) {
            if (bufferingSinceMs == 0L) bufferingSinceMs = now
            val bufferingFor = now - bufferingSinceMs
            val bufFrozen = now - lastBufferedChangeAtMs
            if (bufferingFor >= thresholds.stuckBufferingWindowMs && bufFrozen >= thresholds.stuckBufferingWindowMs) {
                return fire(
                    Reason.STUCK_BUFFERING,
                    "BUFFERING ${bufferingFor}ms sin crecer el buffer (buffered=${s.bufferedPositionMs}ms)"
                )
            }
            return set(Verdict.WATCHING)
        } else {
            bufferingSinceMs = 0L
        }

        return set(Verdict.HEALTHY)
    }

    private fun anchorClocks(now: Long) {
        lastPositionChangeAtMs = now
        lastBufferedChangeAtMs = now
    }

    private fun fire(reason: Reason, detail: String): Verdict {
        stalledEmitted = true
        lastVerdict = Verdict.STALLED
        TramaLog.d(TAG, "IPTV_STALL: reason=$reason detail='$detail'")
        onStalled?.invoke(Stall(reason, detail))
        return Verdict.STALLED
    }

    private fun set(v: Verdict): Verdict {
        lastVerdict = v
        return v
    }

    private companion object {
        const val TAG = "IptvStallWatchdog"
    }
}

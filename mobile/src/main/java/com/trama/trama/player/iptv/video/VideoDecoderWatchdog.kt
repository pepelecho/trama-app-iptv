package com.trama.trama.player.iptv.video

import com.trama.trama.core.util.TramaLog

/**
 * **V-3 — VideoDecoderWatchdog.**
 *
 * Máquina de estados pura (sin Android, sin Media3) que recibe una [Sample] periódica del
 * reproductor y detecta **fallos duros del decoder de vídeo HARDWARE** que se pueden observar de
 * forma fiable desde dentro de la app:
 *
 *  1. [Reason.HW_NO_FIRST_FRAME] — decoder HW inicializado, hay datos bufferizados suficientes y
 *     tras [Thresholds.hwFirstFrameTimeoutMs] **no ha salido ni un frame**. (Caso `965560.ts`:
 *     `c2.google.avc.decoder` abre OK, la VPU inunda errores, 0 frames, BUFFERING permanente.)
 *  2. [Reason.HW_NO_FRAME_PROGRESS] — ya hubo primer frame, pero con el player en READY + playing,
 *     **ni los frames renderizados ni la posición avanzan** durante [Thresholds.noProgressWindowMs].
 *     Se exige que AMBOS estén congelados: un stall en el que el audio sigue (la posición avanza)
 *     NO se marca — eso puede ser degradación de presentación, no un fallo duro (ver `1868968.ts`).
 *  3. [Reason.HW_CODEC_ERROR_FLOOD] — ≥ [Thresholds.codecErrorFloodCount] errores de códec a nivel
 *     MediaCodec/Media3 en [Thresholds.codecErrorFloodWindowMs].
 *
 * **NO detecta** (fuera de alcance de V-3): corrupción visual silenciosa, verde/magenta, P010,
 * stride, buffers tiled, dataspace, errores de presentación HDR, diferencias de color. En concreto
 * `renderedFrameCount > 0` NO se interpreta como "la imagen es correcta".
 *
 * El watchdog **solo actúa sobre decoders HARDWARE**. Con un decoder software se mantiene pasivo
 * (ya es el tier de fallback de MediaCodec; el siguiente sería FFmpeg, que no existe hasta V-4/V-5).
 *
 * Emite [onStalled] **una sola vez por decoder**. La recuperación (reseleccionar decoder vía
 * [VideoDecoderSelector] excluyendo el HW) la hace quien lo posee ([com.trama.trama.player.iptv
 * .IptvPlaybackEngine]); el watchdog no decide el decoder ni toca la Surface/`ColorInfo`/HDR.
 */
class VideoDecoderWatchdog(
    private val thresholds: Thresholds = Thresholds(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /** Fase del reproductor, mapeada desde `Player.STATE_*` por el llamante (sin dependencia Media3). */
    enum class PlayerPhase { IDLE, BUFFERING, READY, ENDED }

    data class Sample(
        val phase: PlayerPhase,
        val playWhenReady: Boolean,
        val videoMime: String?,
        /** Nombre real del decoder de vídeo, o `null` si aún no se ha inicializado ninguno. */
        val decoderName: String?,
        val decoderIsHardware: Boolean,
        val firstFrameRendered: Boolean,
        /** `videoDecoderCounters.renderedOutputBufferCount`. */
        val renderedFrameCount: Int,
        /** `player.currentPosition`. */
        val positionMs: Long,
        /** `player.totalBufferedDurationMs`. */
        val bufferedDurationMs: Long,
        /** Nº acumulado de `onVideoCodecError` en este stream. */
        val codecErrorCount: Int,
    )

    enum class Reason { HW_NO_FIRST_FRAME, HW_NO_FRAME_PROGRESS, HW_CODEC_ERROR_FLOOD }

    data class Stall(
        val videoMime: String?,
        val decoderName: String?,
        val reason: Reason,
        val detail: String,
    )

    enum class Verdict {
        /** Sin decoder aún, o player IDLE/ENDED, o decoder software → el watchdog no evalúa. */
        INACTIVE,

        /** Decoder HW vivo y con progreso (o en pausa / buffering de red normal). */
        HEALTHY,

        /** Decoder HW sin progreso todavía, acumulando tiempo hacia un umbral. */
        WATCHING,

        /** Fallo duro confirmado; [onStalled] ya se emitió. */
        STALLED,
    }

    /**
     * Umbrales. Valores por defecto justificados con la evidencia de HDR-1 y del diagnóstico de
     * `965560.ts` (Pixel 10 Pro). Se pueden ajustar por construcción; **no hay valores mágicos sin
     * explicación**.
     */
    data class Thresholds(
        /**
         * Tiempo máx. desde `onVideoDecoderInitialized` hasta el primer frame en un decoder HW sano.
         * HDR-1: primer frame HW real medido 0.9–3.4 s (incl. HEVC Main10 10-bit); H.264 SD/HD < 1 s.
         * `965560.ts` en HW: 0 frames durante 20 s+. 6000 ms = ~2× el peor caso sano + margen de
         * jitter, y separa `965560` sin ambigüedad.
         */
        val hwFirstFrameTimeoutMs: Long = 6_000L,

        /**
         * Para atribuir "0 frames" al decoder y NO a la red: debe haber ≥ 2 s de muestras
         * bufferizadas. `965560`: la descarga TS va fina y el `SampleQueue` se llena mientras la VPU
         * no consume. Red lenta: `bufferedDurationMs` ≈ 0 → no se dispara.
         */
        val minBufferedMsForDecoderFault: Long = 2_000L,

        /**
         * Camino rápido: con MUCHO buffer ya cargado (≥ este valor) y 0 frames, el fallo es **sin
         * duda** del decoder, no de la red — no hace falta esperar los 6 s completos y dejar tanto
         * tiempo de pantalla negra con audio. Se dispara a [hwFirstFrameFastTimeoutMs].
         * Caso real: canal H.264 1080p que la VPU Tensor no decodifica, con 60 s+ bufferizados.
         * El umbral de buffer es alto a propósito (muy por encima de cualquier buffer "sano"
         * transitorio) para que este camino solo se active cuando NO hay ninguna duda.
         */
        val hwFirstFrameFastBufferMs: Long = 20_000L,
        val hwFirstFrameFastTimeoutMs: Long = 3_000L,

        /**
         * Tras el primer frame: si `renderedFrameCount` NO cambia **y** `positionMs` NO avanza
         * durante esta ventana con el player en READY + playing → stall duro. 5 s ≫ 1 GOP y ≫
         * cualquier hipo normal. Exigir ambos congelados evita marcar drops con clock corriendo
         * (caso HDR `1868968` RUN 5) o una pausa.
         */
        val noProgressWindowMs: Long = 5_000L,

        /** Avance mínimo de `positionMs` entre muestras para considerar que "hay progreso". */
        val positionProgressEpsilonMs: Long = 250L,

        /** Nº de `onVideoCodecError` que constituye un flood. Un decoder sano emite 0. */
        val codecErrorFloodCount: Int = 10,

        /** Ventana del flood de errores de códec. */
        val codecErrorFloodWindowMs: Long = 3_000L,
    )

    var onStalled: ((Stall) -> Unit)? = null

    // --- estado de temporización (por decoder) ---
    private var trackedDecoder: String? = null
    private var decoderFirstSeenAtMs = 0L
    private var lastRenderedCount = -1
    private var lastRenderedChangeAtMs = 0L
    private var lastPositionMs = -1L
    private var lastPositionChangeAtMs = 0L
    private var errorWindowStartAtMs = 0L
    private var errorCountAtWindowStart = 0
    private var stalledEmittedForDecoder = false
    private var loggedHealthy = false
    private var lastVerdict = Verdict.INACTIVE

    /** Reinicia todo el estado. Llamar al empezar un stream nuevo o tras una recuperación. */
    fun reset() {
        trackedDecoder = null
        decoderFirstSeenAtMs = 0L
        lastRenderedCount = -1
        lastRenderedChangeAtMs = 0L
        lastPositionMs = -1L
        lastPositionChangeAtMs = 0L
        errorWindowStartAtMs = 0L
        errorCountAtWindowStart = 0
        stalledEmittedForDecoder = false
        loggedHealthy = false
        lastVerdict = Verdict.INACTIVE
    }

    /** Procesa una muestra periódica. Devuelve el veredicto actual; emite [onStalled] una vez. */
    fun onSample(s: Sample): Verdict {
        val now = clock()

        // Sin decoder, o player parado → inactivo.
        if (s.decoderName == null || s.phase == PlayerPhase.IDLE || s.phase == PlayerPhase.ENDED) {
            return transition(Verdict.INACTIVE, s)
        }
        // Decoder software → el watchdog no actúa (ya es el tier de fallback de MediaCodec).
        if (!s.decoderIsHardware) {
            return transition(Verdict.HEALTHY, s)
        }

        // Cambio de decoder → reinicia los trackers de progreso.
        if (s.decoderName != trackedDecoder) {
            trackedDecoder = s.decoderName
            decoderFirstSeenAtMs = now
            lastRenderedCount = s.renderedFrameCount
            lastRenderedChangeAtMs = now
            lastPositionMs = s.positionMs
            lastPositionChangeAtMs = now
            errorWindowStartAtMs = now
            errorCountAtWindowStart = s.codecErrorCount
            stalledEmittedForDecoder = false
            loggedHealthy = false
        }

        // Actualiza trackers de progreso.
        if (s.renderedFrameCount != lastRenderedCount) {
            lastRenderedCount = s.renderedFrameCount
            lastRenderedChangeAtMs = now
        }
        if (kotlin.math.abs(s.positionMs - lastPositionMs) > thresholds.positionProgressEpsilonMs) {
            lastPositionMs = s.positionMs
            lastPositionChangeAtMs = now
        }

        // Si el usuario no quiere reproducir (pausa), no acumules stall: reancla los relojes.
        if (!s.playWhenReady) {
            lastRenderedChangeAtMs = now
            lastPositionChangeAtMs = now
            return transition(Verdict.HEALTHY, s)
        }

        if (stalledEmittedForDecoder) return transition(Verdict.STALLED, s)

        // Rebúfer de red (BUFFERING con playWhenReady): sin datos no hay frames que renderizar ni
        // posición que avanzar, y eso no dice nada del decoder. Si no se reanclan los relojes de
        // progreso, un rebúfer de 5 s dispara HW_NO_FRAME_PROGRESS en el instante en que el player
        // vuelve a READY (caso real 2026-10-03: VOD a 450 KB/s, underrun a los 10 s, "congelados
        // 5005ms" 100 ms después de READY → recuperación ligera de superficie sin motivo). La
        // Regla 1 (sin primer frame con buffer cargado) sigue evaluándose: usa sus propios relojes.
        if (s.phase == PlayerPhase.BUFFERING) {
            lastRenderedChangeAtMs = now
            lastPositionChangeAtMs = now
        }

        // --- Regla 1: HW sin primer frame ---
        if (!s.firstFrameRendered && s.renderedFrameCount == 0) {
            val elapsed = now - decoderFirstSeenAtMs
            val slowFault = elapsed >= thresholds.hwFirstFrameTimeoutMs &&
                s.bufferedDurationMs >= thresholds.minBufferedMsForDecoderFault
            val fastFault = elapsed >= thresholds.hwFirstFrameFastTimeoutMs &&
                s.bufferedDurationMs >= thresholds.hwFirstFrameFastBufferMs
            if (slowFault || fastFault) {
                return fire(
                    s, Reason.HW_NO_FIRST_FRAME,
                    "sin primer frame ${elapsed}ms tras init, buffer=${s.bufferedDurationMs}ms"
                )
            }
            return transition(Verdict.WATCHING, s)
        }

        // --- Regla 3: sin progreso de frames NI de posición (stall duro) ---
        if (s.firstFrameRendered && s.phase == PlayerPhase.READY) {
            val renderedFrozenFor = now - lastRenderedChangeAtMs
            val positionFrozenFor = now - lastPositionChangeAtMs
            if (renderedFrozenFor >= thresholds.noProgressWindowMs &&
                positionFrozenFor >= thresholds.noProgressWindowMs
            ) {
                return fire(
                    s, Reason.HW_NO_FRAME_PROGRESS,
                    "rendered y posición congelados ${renderedFrozenFor}ms (frames=${s.renderedFrameCount}, pos=${s.positionMs}ms)"
                )
            }
        }

        // --- Regla 2: flood de errores de códec ---
        val windowAge = now - errorWindowStartAtMs
        val errorsInWindow = s.codecErrorCount - errorCountAtWindowStart
        if (errorsInWindow >= thresholds.codecErrorFloodCount &&
            windowAge <= thresholds.codecErrorFloodWindowMs
        ) {
            return fire(
                s, Reason.HW_CODEC_ERROR_FLOOD,
                "$errorsInWindow errores de códec en ${windowAge}ms"
            )
        }
        if (windowAge > thresholds.codecErrorFloodWindowMs) {
            errorWindowStartAtMs = now
            errorCountAtWindowStart = s.codecErrorCount
        }

        return transition(Verdict.HEALTHY, s)
    }

    private fun fire(s: Sample, reason: Reason, detail: String): Verdict {
        stalledEmittedForDecoder = true
        val stall = Stall(s.videoMime, s.decoderName, reason, detail)
        TramaLog.d(
            TAG,
            "IPTV_WATCHDOG: codec=${s.videoMime} decoder=${s.decoderName} hardware=true " +
                "state=STALLED reason=$reason detail='$detail'"
        )
        lastVerdict = Verdict.STALLED
        onStalled?.invoke(stall)
        return Verdict.STALLED
    }

    private fun transition(v: Verdict, s: Sample): Verdict {
        if (v == Verdict.HEALTHY && !loggedHealthy && s.decoderIsHardware && s.firstFrameRendered) {
            loggedHealthy = true
            TramaLog.d(
                TAG,
                "IPTV_WATCHDOG: codec=${s.videoMime} decoder=${s.decoderName} " +
                    "hardware=true state=HEALTHY"
            )
        }
        lastVerdict = v
        return v
    }

    private companion object {
        const val TAG = "IptvWatchdog"
    }
}

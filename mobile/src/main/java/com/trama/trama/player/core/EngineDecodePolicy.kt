package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode

/**
 * Tipo de dispositivo **a efectos de política de decodificación**. Solo discrimina TV; no hay
 * clasificación por CPU / núcleos / benchmark (decisión deliberada).
 */
enum class PlaybackDeviceType {
    MOBILE,
    TV;

    companion object {
        fun of(isTelevision: Boolean): PlaybackDeviceType = if (isTelevision) TV else MOBILE
    }
}

/**
 * Decodificador de vídeo **realmente** utilizado, derivado de (motor + modo + tipo de dispositivo).
 * Es la etiqueta del log de diagnóstico `PLAYBACK_ENGINE_SELECT` y el criterio con el que más
 * adelante se hará la selección por canal.
 */
enum class EffectiveVideoDecoder {
    /** Media3, MediaCodec con decoder **hardware**. */
    MEDIA3_HARDWARE,

    /**
     * Media3, MediaCodec con decoder **software** (`c2.android.*`). **NO** es nuestro
     * `FfmpegVideoRenderer`. Es la ruta de "Media3 + Software" en TV.
     */
    MEDIA3_SOFTWARE,

    /**
     * Media3, política **automática** (HW → SW MediaCodec, y en MÓVIL además → FFmpeg si el formato
     * está cubierto). La decisión final por `Format` la registra `IPTV_DECODER_POLICY`.
     */
    MEDIA3_AUTO,

    /**
     * Nuestro `FfmpegVideoRenderer` (`:media3-ffmpeg`). **Solo** Media3 + Software + **MÓVIL**.
     * Comportamiento de referencia: no se toca su pipeline. (Si el `Format` concreto no lo cubre
     * [com.trama.trama.player.iptv.video.FfmpegVideoSupport], el selector cae a `MEDIACODEC_SW`;
     * esta etiqueta describe la ruta pretendida por la selección de UI.)
     */
    FFMPEG,

    /** LibVLC, decodificación por hardware (`:hwdec=mediacodec`). */
    LIBVLC_HARDWARE,

    /** LibVLC, decodificación por software (`:hwdec=none`). */
    LIBVLC_SOFTWARE,

    /** LibVLC, automático (hardware con memoria de fallback por canal). */
    LIBVLC_AUTO,
}

/**
 * **Única fuente de verdad** para resolver
 *
 * ```
 * PlayerEngineType + VideoDecoderMode + PlaybackDeviceType  →  implementación real de decodificación
 * ```
 *
 * Los dos motores ([PlayerEngineType.MEDIA3] y [PlayerEngineType.LIBVLC]) son independientes: esta
 * política **no** mezcla uno con otro ni describe ningún fallback automático entre motores. "Motor"
 * y "modo de decodificación" son dos dimensiones separadas; `AUTO` significa el automático **del
 * motor seleccionado**, nunca una mezcla.
 *
 * ## Regla deliberada de Media3 + Software
 *
 *  - **MÓVIL** → `Media3 + Software` usa **nuestro `FfmpegVideoRenderer` actual** (multihilo + NEON).
 *    Es el comportamiento de referencia y no se modifica.
 *  - **TV / dispositivo tratado como TV** → `Media3 + Software` usa el **decoder software propio de
 *    Media3** (`c2.android.*` vía MediaCodec), **sin pasar por nuestra integración FFmpeg de vídeo**.
 *
 * Esto es **intencionado**. No se detecta si la TV tiene CPU suficiente, no hay heurística por
 * número de núcleos ni benchmark: la regla es simplemente *TV → Media3 Software → sin nuestro
 * FFmpeg de vídeo*, aunque el dispositivo pudiera con él. El motivo: nuestro FFmpeg de vídeo va
 * bien en móvil pero en cajas de Android TV débiles su presentación se convierte en un cuello de
 * botella; evitarlo ahí es más simple y predecible que intentar decidirlo dinámicamente.
 *
 * **El audio FFmpeg no se ve afectado**: `:media3-ffmpeg` sigue aportando `FfmpegAudioRenderer`
 * (E-AC3, etc.) en todas las plataformas. Esta política solo habla de la ruta de **vídeo**.
 *
 * LibVLC mantiene su comportamiento en todas las plataformas (incluida la decodificación por
 * software en TV, que ahí es la vía "software" real: elegir LibVLC como motor).
 */
object EngineDecodePolicy {

    data class Resolution(
        val engine: PlayerEngineType,
        val decodeMode: VideoDecoderMode,
        val deviceType: PlaybackDeviceType,
        val effectiveDecoder: EffectiveVideoDecoder,
        /**
         * **Solo Media3.** `true` ⇒ el selector de vídeo de Media3
         * ([com.trama.trama.player.iptv.video.IptvVideoDecoderSelector]) puede enrutar el **vídeo**
         * a nuestro `FfmpegVideoRenderer`, y [com.trama.trama.player.iptv.decoder.IptvRenderersFactory]
         * añade ese renderer al pipeline.
         *
         * `true` **solo** en Media3 + MÓVIL. En TV es **siempre** `false` (regla deliberada de
         * arriba). Para LibVLC es `false` (FFmpeg de vídeo no está en ese pipeline). No afecta al
         * audio FFmpeg.
         */
        val allowCustomFfmpegVideo: Boolean,
    ) {
        /** Línea única para el log de selección/inicialización (no por frame). */
        fun logLine(): String =
            "PLAYBACK_ENGINE_SELECT: PlaybackEngine=${engine.name} DecodeMode=${decodeMode.name} " +
                "DeviceType=${deviceType.name} EffectiveDecoder=${effectiveDecoder.name}"
    }

    fun resolve(
        engine: PlayerEngineType,
        decodeMode: VideoDecoderMode,
        deviceType: PlaybackDeviceType,
    ): Resolution = when (engine) {
        PlayerEngineType.LIBVLC -> Resolution(
            engine = engine,
            decodeMode = decodeMode,
            deviceType = deviceType,
            effectiveDecoder = when (decodeMode) {
                VideoDecoderMode.HARDWARE -> EffectiveVideoDecoder.LIBVLC_HARDWARE
                VideoDecoderMode.SOFTWARE -> EffectiveVideoDecoder.LIBVLC_SOFTWARE
                VideoDecoderMode.AUTO -> EffectiveVideoDecoder.LIBVLC_AUTO
            },
            allowCustomFfmpegVideo = false,
        )

        PlayerEngineType.MEDIA3 -> {
            // Regla deliberada: nuestro FfmpegVideoRenderer de VÍDEO solo en móvil.
            val allowFfmpegVideo = deviceType == PlaybackDeviceType.MOBILE
            Resolution(
                engine = engine,
                decodeMode = decodeMode,
                deviceType = deviceType,
                effectiveDecoder = when (decodeMode) {
                    VideoDecoderMode.HARDWARE -> EffectiveVideoDecoder.MEDIA3_HARDWARE
                    VideoDecoderMode.SOFTWARE ->
                        if (allowFfmpegVideo) EffectiveVideoDecoder.FFMPEG
                        else EffectiveVideoDecoder.MEDIA3_SOFTWARE
                    VideoDecoderMode.AUTO -> EffectiveVideoDecoder.MEDIA3_AUTO
                },
                allowCustomFfmpegVideo = allowFfmpegVideo,
            )
        }
    }
}

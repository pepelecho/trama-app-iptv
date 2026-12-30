package com.trama.trama.player.iptv.video

/**
 * Contrato para decidir a qué ruta de decodificación de vídeo ([VideoDecoderTarget]) debe ir un
 * stream. **Device-agnóstico:** la decisión se basa en las características del `Format` (códec,
 * profile, level, bitdepth, resolución, fps, [HdrType]) + las **capacidades reales del dispositivo**
 * (`MediaCodecInfo.isFormatSupported`, `hardwareAccelerated`, `softwareOnly`) + la **evidencia de
 * comportamiento** observada por el [VideoDecoderWatchdog] en esta sesión. No depende de listas
 * previas de canales ni de URLs, y funciona con un stream/dispositivo nunca vistos.
 *
 * V-5: la ruta [VideoDecoderTarget.FFMPEG] está integrada de verdad. Prioridad en `AUTO`:
 * `MEDIACODEC_HW` → `MEDIACODEC_SW` → `FFMPEG`, siempre que cada tier sea **realmente** compatible.
 * FFmpeg **nunca** es la ruta por defecto.
 */
interface VideoDecoderSelector {

    fun select(request: VideoDecoderRequest): VideoDecoderPlan
}

data class VideoDecoderRequest(
    val video: StreamVideoInfo,
    val userPreference: VideoDecoderPreference = VideoDecoderPreference.AUTO,
    /** ¿Algún decoder **hardware** de MediaCodec soporta este `Format`? (capacidad real). */
    val hardwareSupportsFormat: Boolean = true,
    /** ¿Algún decoder **software** de MediaCodec soporta este `Format`? */
    val softwareSupportsFormat: Boolean = true,
    /**
     * ¿La ruta **FFmpeg vídeo** (`FfmpegVideoRenderer`, `:media3-ffmpeg`) es **realmente** capaz de
     * decodificar este `Format`? No es "la `.so` trae vídeo": incorpora códec + bit depth + HDR
     * **validados end-to-end** (V-5: H.264 8-bit SDR). Lo calcula [IptvMediaCodecVideoRenderer] vía
     * [FfmpegVideoSupport]; en tests se inyecta como los otros dos flags.
     */
    val ffmpegSupportsFormat: Boolean = false,
)

/**
 * Preferencia de ruta de decodificación de vídeo.
 *
 * `AUTO` / `HARDWARE` / `SOFTWARE` son los tres modos del sistema. `FORCE_FFMPEG` es **solo** para el
 * harness de depuración (`-e videoDecoder ffmpeg`) y no se expone en producción.
 */
enum class VideoDecoderPreference {
    /** La política decide: HW si es viable → SW MediaCodec → FFmpeg, en ese orden de prioridad. */
    AUTO,

    /**
     * El usuario exige **MediaCodec hardware**. El selector devuelve siempre `MEDIACODEC_HW`; el
     * [VideoDecoderWatchdog] puede **diagnosticar** un fallo pero **no** degrada a SW/FFmpeg
     * (ver `IptvPlaybackEngine.onVideoDecoderStall`). Nunca hay salto silencioso.
     */
    HARDWARE,

    /**
     * El usuario prefiere una **ruta software**: `FFMPEG` si la ruta FFmpeg es realmente compatible;
     * si no, `MEDIACODEC_SW` si un decoder SW soporta el `Format`. Si **ninguna** ruta software
     * soporta el `Format` pero un decoder HW sí, se usa `MEDIACODEC_HW`: forzar un `c2.android.*`
     * que no soporta el perfil solo produce "códec no compatible" (HEVC Main10 / HDR 4K).
     */
    SOFTWARE,

    /** **Solo harness debug.** Fuerza `FFMPEG` sin pasar por la política. No expuesto en release. */
    FORCE_FFMPEG,
}

data class VideoDecoderPlan(
    val target: VideoDecoderTarget,
    /** Motivo legible para el log `IPTV_DECODER_POLICY`. */
    val reason: String,
)

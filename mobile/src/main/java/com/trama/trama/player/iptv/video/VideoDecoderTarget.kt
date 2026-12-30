package com.trama.trama.player.iptv.video

/**
 * A qué ruta de decodificación de vídeo debe ir un stream. La decisión la toma
 * [VideoDecoderSelector] a partir de las capacidades reales del dispositivo + la preferencia del
 * usuario + la evidencia de sesión del [VideoDecoderWatchdog], y la aplica
 * [com.trama.trama.player.iptv.decoder.IptvMediaCodecVideoRenderer] por `Format`.
 *
 * Prioridad en `AUTO`: [MEDIACODEC_HW] → [MEDIACODEC_SW] → [FFMPEG]. FFmpeg **nunca** es la ruta
 * por defecto.
 */
enum class VideoDecoderTarget {
    /** MediaCodec con decoder hardware (`MediaCodecInfo.hardwareAccelerated`). Ruta preferente. */
    MEDIACODEC_HW,

    /** MediaCodec con decoder software (`MediaCodecInfo.softwareOnly`, p. ej. `c2.android.avc.decoder`). */
    MEDIACODEC_SW,

    /**
     * `FfmpegVideoRenderer` (`:media3-ffmpeg`). Ruta de **compatibilidad** — solo cuando MediaCodec
     * (HW y SW) no es viable y FFmpeg soporta el `Format` de verdad ([FfmpegVideoSupport]).
     * V-5: validado para H.264 8-bit SDR.
     */
    FFMPEG,
}

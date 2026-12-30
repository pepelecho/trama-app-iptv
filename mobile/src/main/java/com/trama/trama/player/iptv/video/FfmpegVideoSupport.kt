package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary

/**
 * **V-5 / V-5.1 / V-5.2 / V-5.3** — ¿la ruta **FFmpeg vídeo** puede decodificar **realmente** este
 * `Format`?
 *
 * Cadena de comprobaciones (cada eslabón es necesario, ninguno suficiente):
 * ```
 * FFmpeg decoder disponible  (FfmpegLibrary.isAvailable + supportsFormat(mime))
 *   ≠ FFmpeg puede decodificar el formato
 *   ≠ el JNI de vídeo puede entregar el frame  (solo YUV420P/YUVJ420P 8-bit)
 *   ≠ el renderer Media3 puede consumirlo
 *   ≠ reproducción end-to-end EN TIEMPO REAL
 * ```
 *
 * **IMPORTANTE — esto NO cambia la prioridad de selección.** Solo declara qué códecs sabe manejar
 * la ruta FFmpeg. En `AUTO`, [IptvVideoDecoderSelector] comprueba `hardwareSupportsFormat` y luego
 * `softwareSupportsFormat` ANTES de `ffmpegSupportsFormat`: FFmpeg solo entra si NO hay decoder
 * MediaCodec HW ni SW válido para el `Format`. Con `FORCE_FFMPEG` (harness debug) el selector
 * devuelve `FFMPEG` sin consultar este objeto.
 *
 * **Formatos con soporte real end-to-end en producción (validados en dispositivo):**
 *  - **H.264** 8-bit 4:2:0 SDR/desconocido — `yuv420p` → PLAYING fluido (incl. High Profile).
 *    `50321`, `965560`. (V-5)
 *  - **MPEG-1/2** 8-bit 4:2:0 — `yuv420p` → PLAYING en tiempo real. `1778339`. (V-5.2)
 *    El Pixel de pruebas **no tiene decoder MPEG-2 de MediaCodec** → FFmpeg es la única vía.
 *    Interlazado: se muestra con peine (deinterlace = fase posterior, necesita avfilter).
 *  - **VP9** Profile 0 8-bit 4:2:0 SDR — `yuv420p` → PLAYING en tiempo real (720p y 1080p,
 *    WebM+Opus / MP4+AAC, superframes incluidos). `vp9_*` locales, Fase B. (V-5.3)
 *    **Fallback puro:** MediaCodec (HW `c2.google.vp9` + SW `c2.android.vp9`) cubre VP9 en casi
 *    todo Android; `AUTO` solo llega a FFmpeg si el dispositivo carece de ambos. A 1080p el decode
 *    SW va al límite de tiempo real bajo carga térmica sostenida (dato de Fase B).
 *
 * **Caracterizado pero NO declarado compatible:**
 *  - **HEVC (H.265) Main 8-bit SDR** — FFmpeg lo decodifica, `yuv420p`, imagen correcta, llega a
 *    PLAYING; **pero a 4K el decoder SW de FFmpeg NO va en tiempo real en el Tensor** (se descartan
 *    frames, se congela). No hay canal HEVC 1080p para fijar un techo de resolución seguro. Se deja
 *    solo accesible por `FORCE_FFMPEG` (harness debug). (V-5.1)
 *  - **HEVC Main10 / VP9 Profile 2 / cualquier 10-12 bit** — FFmpeg decodifica, pixel format
 *    `yuv420p10le`, el JNI devuelve `UNSUPPORTED_PIXFMT`. Requiere trabajo de pixel format en el
 *    JNI (fase posterior) + presentación HDR (V-6). La guarda `lumaBitdepth > 8` los excluye aquí.
 *  - **AV1, VP8** — no compilados en `libffmpegJNI.so`, `getCodecName` no los mapea.
 *
 * Lo consume [IptvMediaCodecVideoRenderer] (calcula `ffmpegSupportsFormat` del [VideoDecoderRequest])
 * y `IptvPlaybackEngine` (pre-check de recuperación del watchdog). No hace tone-mapping, no altera
 * `ColorInfo`.
 */
@OptIn(UnstableApi::class)
object FfmpegVideoSupport {

    /**
     * MIMEs de vídeo cuyo path FFmpeg está validado end-to-end EN TIEMPO REAL.
     *
     * Estar aquí NO da prioridad frente a MediaCodec: en `AUTO` FFmpeg es el 3.er tier (después de
     * HW y SW MediaCodec). Ver [IptvVideoDecoderSelector].
     */
    private val SUPPORTED_MIME_TYPES = setOf(
        MimeTypes.VIDEO_H264,   // V-5
        MimeTypes.VIDEO_MPEG2,  // V-5.2
        MimeTypes.VIDEO_MPEG,   // V-5.2 (MPEG-1)
        MimeTypes.VIDEO_VP9,    // V-5.3 (Profile 0 8-bit; fallback puro, MediaCodec por delante)
    )

    fun canDecode(format: Format): Boolean {
        val mime = format.sampleMimeType ?: return false
        val luma = format.colorInfo?.lumaBitdepth ?: Format.NO_VALUE
        val hdr = HdrType.of(mime, format.colorInfo)
        return isEndToEndSupported(mime, luma, hdr) && nativeHasDecoder(mime)
    }

    fun canDecode(video: StreamVideoInfo): Boolean {
        val mime = video.sampleMimeType ?: return false
        return isEndToEndSupported(mime, video.lumaBitdepth, video.hdrType) && nativeHasDecoder(mime)
    }

    /**
     * Parte **pura** (sin código nativo, testeable en JVM) de [canDecode]: ¿el códec + profundidad de
     * bits + rango dinámico están dentro de lo validado end-to-end en tiempo real? No comprueba si el
     * `.so` trae el decoder — eso lo hace [nativeHasDecoder].
     *
     * V-5.3: **H.264**, **MPEG-1/2** y **VP9** (Profile 0), 8-bit, SDR o rango dinámico no declarado.
     */
    fun isEndToEndSupported(mime: String, lumaBitdepth: Int, hdrType: HdrType): Boolean {
        if (SUPPORTED_MIME_TYPES.none { it.equals(mime, ignoreCase = true) }) return false
        return canDeliverPixelFormat(lumaBitdepth, hdrType)
    }

    /**
     * ¿Puede el **JNI de vídeo** entregar el frame de este `Format`, sea cual sea el códec?
     * Independiente de [SUPPORTED_MIME_TYPES]: solo mira profundidad de bits y rango dinámico.
     *
     * Lo usa `IptvFfmpegVideoRenderer.supportsFormat` para que el `TrackSelector` de Media3 **no**
     * elija nunca `FfmpegVideoRenderer` para 10-bit/HDR. Caso real (2026-10-02, emulador, HEVC
     * Main10 4K): el MediaCodec SW no llegaba al nivel, el renderer FFmpeg se declaraba `HANDLED`
     * solo por el MIME, Media3 se lo daba, FFmpeg decodificaba a `yuv420p10le`, el JNI descartaba 20
     * frames seguidos y la reproducción moría con "Formato de stream no reconocido".
     */
    fun canDeliverPixelFormat(lumaBitdepth: Int, hdrType: HdrType): Boolean {
        // El JNI de vídeo solo entrega YUV420P 8-bit. 10-bit (yuv420p10le) → UNSUPPORTED_PIXFMT.
        if (lumaBitdepth != Format.NO_VALUE && lumaBitdepth > 8) return false
        // Solo SDR (o rango dinámico no declarado). HDR de presentación es V-6.
        return when (hdrType) {
            HdrType.SDR, HdrType.UNKNOWN -> true
            HdrType.HDR10, HdrType.HDR10_PLUS, HdrType.HLG, HdrType.DOLBY_VISION -> false
        }
    }

    fun canDeliverPixelFormat(format: Format): Boolean {
        val luma = format.colorInfo?.lumaBitdepth ?: Format.NO_VALUE
        return canDeliverPixelFormat(luma, HdrType.of(format.sampleMimeType, format.colorInfo))
    }

    private fun nativeHasDecoder(mime: String): Boolean = runCatching {
        FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mime)
    }.getOrDefault(false)
}

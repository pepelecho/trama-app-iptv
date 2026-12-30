package com.trama.trama.player.iptv.decoder

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.iptv.video.FfmpegVideoSupport

/**
 * [FfmpegVideoRenderer] del motor Media3 (`player/iptv`) con `supportsFormat` acotado a lo que el
 * **JNI de vídeo** puede entregar: 8-bit 4:2:0 SDR ([FfmpegVideoSupport.canDeliverPixelFormat]).
 *
 * El renderer base se declara `FORMAT_HANDLED` solo con que exista el decoder FFmpeg para el MIME.
 * Eso basta para que el `TrackSelector` de Media3 lo prefiera cuando el `MediaCodecVideoRenderer`
 * devuelve `FORMAT_EXCEEDS_CAPABILITIES` (p. ej. `c2.android.hevc.decoder` sin nivel para 4K
 * Main10), y entonces FFmpeg decodifica a `yuv420p10le`, el JNI descarta 20 frames seguidos y la
 * reproducción muere con "Formato de stream no reconocido" (visto en emulador el 2026-10-02).
 * Aquí, para 10-bit/HDR, se devuelve `FORMAT_UNSUPPORTED_SUBTYPE` y la pista se queda en MediaCodec.
 *
 * No cambia la prioridad en el resto de casos: el selector por `Format`
 * ([IptvMediaCodecVideoRenderer]) sigue decidiendo cuándo se cede la pista a FFmpeg.
 */
@OptIn(UnstableApi::class)
class IptvFfmpegVideoRenderer(
    context: Context,
    allowedJoiningTimeMs: Long,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
) : FfmpegVideoRenderer(
    context,
    allowedJoiningTimeMs,
    eventHandler,
    eventListener,
    maxDroppedFramesToNotify,
) {

    private val loggedRejects = HashSet<String>()

    override fun supportsFormat(format: Format): Int {
        if (format.sampleMimeType != null && !FfmpegVideoSupport.canDeliverPixelFormat(format)) {
            val key = "${format.sampleMimeType}|${format.colorInfo?.lumaBitdepth}|${format.colorInfo?.colorTransfer}"
            if (loggedRejects.add(key)) {
                TramaLog.d(
                    TAG,
                    "IPTV_DECODER_POLICY: FfmpegVideoRenderer rechaza ${format.sampleMimeType} " +
                        "luma=${format.colorInfo?.lumaBitdepth} transfer=${format.colorInfo?.colorTransfer} " +
                        "(el JNI solo entrega 8-bit SDR) -> FORMAT_UNSUPPORTED_SUBTYPE"
                )
            }
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
        }
        return super.supportsFormat(format)
    }

    private companion object {
        const val TAG = "IptvDecoderPolicy"
    }
}

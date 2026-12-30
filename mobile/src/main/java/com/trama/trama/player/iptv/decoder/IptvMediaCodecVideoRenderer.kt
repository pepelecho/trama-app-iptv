package com.trama.trama.player.iptv.decoder

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.iptv.video.FfmpegVideoSupport
import com.trama.trama.player.iptv.video.HdrStartupTrace
import com.trama.trama.player.iptv.video.StreamVideoInfo
import com.trama.trama.player.iptv.video.VideoDecoderPlan
import com.trama.trama.player.iptv.video.VideoDecoderPreference
import com.trama.trama.player.iptv.video.VideoDecoderRequest
import com.trama.trama.player.iptv.video.VideoDecoderSelector
import com.trama.trama.player.iptv.video.VideoDecoderTarget

/**
 * `MediaCodecVideoRenderer` del motor Media3 (`player/iptv`) que aplica la decisión de
 * [VideoDecoderSelector] **por `Format`**.
 *
 * El hook es `getDecoderInfos(MediaCodecSelector, Format, requiresSecureDecoder)` — el único punto
 * de Media3 1.11.0 que ve el `Format` completo (el `MediaCodecSelector` solo ve el MIME). Aquí:
 *  1. se calculan las **capacidades reales** para este `Format`: `MediaCodecInfo.isFormatSupported`
 *     sobre los decoders HW y SW (sin mirar fabricante ni nombre de decoder) + si la ruta FFmpeg
 *     vídeo es **realmente** compatible ([FfmpegVideoSupport], distinto de "la `.so` existe");
 *  2. se llama a [VideoDecoderSelector] con esas capacidades + la preferencia del usuario + la
 *     evidencia de sesión (watchdog → blocklist);
 *  3. según el `target`: `MEDIACODEC_HW` → filtra `hardwareAccelerated && !softwareOnly`;
 *     `MEDIACODEC_SW` → filtra `softwareOnly`; `FFMPEG` → devuelve lista vacía + `supportsFormat`
 *     devuelve `FORMAT_UNSUPPORTED_SUBTYPE` → el `TrackSelector` elige `FfmpegVideoRenderer`.
 *
 * Si el filtro MediaCodec deja la lista vacía (target HW/SW sin decoder en el dispositivo), **no**
 * se bloquea la reproducción: se devuelve la lista por defecto y se registra. No decide
 * presentación ni toca `ColorInfo`/Surface (eso es V-6).
 */
@OptIn(UnstableApi::class)
class IptvMediaCodecVideoRenderer @Suppress("DEPRECATION") constructor(
    context: Context,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
    private val videoDecoderSelector: VideoDecoderSelector,
    private val hdrTrace: HdrStartupTrace? = null,
    /** Preferencia de ruta de vídeo (`AUTO`/`HARDWARE`/`SOFTWARE`; `FORCE_FFMPEG` solo debug). En
     *  producción es siempre `AUTO`. */
    private val videoDecoderPreference: () -> VideoDecoderPreference = { VideoDecoderPreference.AUTO },
    /**
     * **Solo harness debug (V-5.1).** Simula un dispositivo sin decoder **software de MediaCodec**
     * para este `Format` (fuerza `softwareSupportsFormat = false` en el selector). Permite probar
     * end-to-end la ruta `HW → (SW no compatible) → FFmpeg`. `false` en producción.
     */
    private val debugSimulateNoMediaCodecSw: () -> Boolean = { false },
    /**
     * ¿Puede el pipeline usar nuestro `FfmpegVideoRenderer` de vídeo? Fuente de verdad:
     * [com.trama.trama.player.core.EngineDecodePolicy] (`true` solo en móvil; `false` en TV — regla
     * deliberada). El harness debug lo fuerza a `false` para ver el `c2.android.*` SW de referencia.
     * `false` ⇒ `ffmpegSupportsFormat = false` en el selector.
     */
    private val allowFfmpegVideo: () -> Boolean = { true },
) : MediaCodecVideoRenderer(
    context,
    mediaCodecSelector,
    allowedJoiningTimeMs,
    eventHandler,
    eventListener,
    maxDroppedFramesToNotify,
) {

    private val rendererContext: Context = context.applicationContext
    private val loggedSignatures = HashSet<String>()
    private var toneMapLogged = false

    /**
     * PRUEBA DIAGNÓSTICA V-6 (temporal — [FORCE_TONEMAP_HDR_TO_SDR]).
     *
     * Media3 1.11.0 pasa el `ColorInfo` HDR al códec pero **no pide tone-mapping**; con la pantalla
     * en modo SDR y una `SurfaceView` "pelada", los frames HLG/10-bit se componen mal (rayas
     * verde/magenta). Aquí, para vídeo HDR, se añade `KEY_COLOR_TRANSFER_REQUEST = SDR` al
     * `MediaFormat` de configuración (API 33+) → se pide al decoder HW que entregue el frame ya
     * tone-mapeado a SDR/BT709.
     *
     * NO altera `Format`/`ColorInfo` de Trama. Solo afecta a vídeo con transfer HDR (ST2084/HLG);
     * SDR (50321, 965560) no se toca. `false` = desactivado.
     */
    override fun getMediaFormat(
        format: Format,
        codecMimeType: String,
        codecMaxValues: CodecMaxValues,
        codecOperatingRate: Float,
        deviceNeedsNoPostProcessWorkaround: Boolean,
        tunnelingAudioSessionId: Int
    ): MediaFormat {
        val mediaFormat = super.getMediaFormat(
            format,
            codecMimeType,
            codecMaxValues,
            codecOperatingRate,
            deviceNeedsNoPostProcessWorkaround,
            tunnelingAudioSessionId
        )
        if (FORCE_TONEMAP_HDR_TO_SDR &&
            Build.VERSION.SDK_INT >= 33 &&
            ColorInfo.isTransferHdr(format.colorInfo)
        ) {
            mediaFormat.setInteger(
                MediaFormat.KEY_COLOR_TRANSFER_REQUEST,
                MediaFormat.COLOR_TRANSFER_SDR_VIDEO
            )
            if (!toneMapLogged) {
                toneMapLogged = true
                TramaLog.d(
                    TAG,
                    "IPTV_DECODER_POLICY: HDR tone-map -> KEY_COLOR_TRANSFER_REQUEST=SDR " +
                        "(${format.sampleMimeType}, transfer=${format.colorInfo?.colorTransfer})"
                )
            }
        }
        return mediaFormat
    }

    /**
     * HDR-1 (SOLO OBSERVA): registra el `MediaFormat` **de salida del decoder** — color format,
     * standard/transfer/range, stride, slice-height, tamaño, crop y HDR static info — para
     * correlacionar con el momento en que la imagen se vuelve visualmente correcta. No modifica nada.
     */
    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        super.onOutputFormatChanged(format, mediaFormat)
        val trace = hdrTrace ?: return
        if (mediaFormat == null) {
            trace.mark("decoderOutputFormat", "mediaFormat=null format.color=${colorInfoBrief(format)}")
            return
        }
        trace.mark(
            "decoderOutputFormat",
            "colorFormat=${intKey(mediaFormat, MediaFormat.KEY_COLOR_FORMAT)} " +
                "colorStandard=${intKey(mediaFormat, MediaFormat.KEY_COLOR_STANDARD)} " +
                "colorTransfer=${intKey(mediaFormat, MediaFormat.KEY_COLOR_TRANSFER)} " +
                "colorRange=${intKey(mediaFormat, MediaFormat.KEY_COLOR_RANGE)} " +
                "stride=${intKey(mediaFormat, MediaFormat.KEY_STRIDE)} " +
                "sliceHeight=${intKey(mediaFormat, MediaFormat.KEY_SLICE_HEIGHT)} " +
                "size=${intKey(mediaFormat, MediaFormat.KEY_WIDTH)}x${intKey(mediaFormat, MediaFormat.KEY_HEIGHT)} " +
                "crop=[${intKey(mediaFormat, "crop-left")},${intKey(mediaFormat, "crop-top")}," +
                "${intKey(mediaFormat, "crop-right")},${intKey(mediaFormat, "crop-bottom")}] " +
                "hdrStatic=${if (mediaFormat.containsKey(MediaFormat.KEY_HDR_STATIC_INFO)) "sí" else "no"} " +
                "format.color=${colorInfoBrief(format)}"
        )
    }

    /**
     * V-4/V-5: si el selector pide `FFMPEG` para este `Format`, este renderer MediaCodec se declara
     * **incapaz** → el `TrackSelector` elige `FfmpegVideoRenderer`. (Sin esto, `supportsFormat`
     * usa la ruta estática de Media3 y no ve el filtro de `getDecoderInfos`, así que el renderer
     * quedaría seleccionado y fallaría en `initCodec`.) La decisión usa las **mismas** capacidades
     * (HW/SW/FFmpeg reales) que [getDecoderInfos] — [selectPlan].
     */
    override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int {
        // El TrackSelector consulta cada renderer contra TODAS las pistas: para audio/subtítulos,
        // delega en la base (que devuelve FORMAT_UNSUPPORTED_TYPE) sin ejecutar la política.
        if (!MimeTypes.isVideo(format.sampleMimeType)) {
            return super.supportsFormat(mediaCodecSelector, format)
        }
        val all = runCatching { super.getDecoderInfos(mediaCodecSelector, format, false) }
            .getOrDefault(emptyList())
        if (selectPlan(all, format).target == VideoDecoderTarget.FFMPEG) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
        }
        return super.supportsFormat(mediaCodecSelector, format)
    }

    /**
     * Ejecuta [VideoDecoderSelector] con las **capacidades reales** de este dispositivo para el
     * `Format` (device-agnóstico: solo si HW/SW/FFmpeg soportan el `Format`, nunca por fabricante ni
     * por nombre de decoder) + la preferencia del usuario + la evidencia de sesión (blocklist).
     * Registra el bloque `IPTV_DECODER_POLICY` **una vez** por combinación — da igual si Media3
     * llega por [supportsFormat] o por [getDecoderInfos].
     */
    private fun selectPlan(all: List<MediaCodecInfo>, format: Format): VideoDecoderPlan {
        val hwSupports = all.any { it.hardwareAccelerated && !it.softwareOnly && deviceDecoderSupports(it, format) }
        val swSupports = all.any { it.softwareOnly && deviceDecoderSupports(it, format) } &&
            !debugSimulateNoMediaCodecSw()
        val plan = videoDecoderSelector.select(
            VideoDecoderRequest(
                video = StreamVideoInfo.from(format),
                userPreference = videoDecoderPreference(),
                hardwareSupportsFormat = hwSupports,
                softwareSupportsFormat = swSupports,
                ffmpegSupportsFormat = FfmpegVideoSupport.canDecode(format) && allowFfmpegVideo(),
            )
        )
        logPlanOnce(StreamVideoInfo.from(format), plan, all)
        return plan
    }

    override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean
    ): List<MediaCodecInfo> {
        val all = super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
        if (!MimeTypes.isVideo(format.sampleMimeType)) return all
        val plan = selectPlan(all, format)

        if (plan.target == VideoDecoderTarget.FFMPEG) {
            // Se cede la pista a FfmpegVideoRenderer: lista vacía → este renderer MediaCodec se
            // declara incapaz y el TrackSelector prueba el siguiente.
            return emptyList()
        }

        val filtered: List<MediaCodecInfo> = when (plan.target) {
            VideoDecoderTarget.MEDIACODEC_HW -> all.filter { it.hardwareAccelerated && !it.softwareOnly }
            VideoDecoderTarget.MEDIACODEC_SW -> all.filter { it.softwareOnly }
            VideoDecoderTarget.FFMPEG -> emptyList() // ya tratado arriba
        }

        if (filtered.isEmpty()) {
            // No hay decoder del tier pedido en este dispositivo: no se bloquea la reproducción,
            // se devuelve la lista por defecto (solo puede pasar en AUTO — SOFTWARE/HARDWARE ya
            // habrían resuelto a FFmpeg o al único tier viable en el selector).
            TramaLog.d(TAG, "IPTV_DECODER_POLICY: note=no ${plan.target} decoder on this device -> default MediaCodec list")
            return all
        }
        return filtered
    }

    private fun deviceDecoderSupports(info: MediaCodecInfo, format: Format): Boolean =
        runCatching { info.isFormatSupported(rendererContext, format) }.getOrDefault(false)

    private fun logPlanOnce(video: StreamVideoInfo, plan: VideoDecoderPlan, all: List<MediaCodecInfo>) {
        val signature = "${video.sampleMimeType}|${video.codecProfile}|${video.codecLevel}|" +
            "${video.width}x${video.height}|${video.hdrType}|${videoDecoderPreference()}|${plan.target}"
        if (!loggedSignatures.add(signature)) return

        val decoders = when (plan.target) {
            VideoDecoderTarget.MEDIACODEC_HW -> all.filter { it.hardwareAccelerated && !it.softwareOnly }
            VideoDecoderTarget.MEDIACODEC_SW -> all.filter { it.softwareOnly }
            VideoDecoderTarget.FFMPEG -> emptyList()
        }
        val sb = StringBuilder("IPTV_DECODER_POLICY:\n")
        sb.append("  preference=${videoDecoderPreference()}\n")
        sb.append("  ${video.sampleMimeType}\n")
        sb.append("  target=${plan.target}\n")
        sb.append("  reason=${plan.reason}")
        when (plan.target) {
            VideoDecoderTarget.FFMPEG -> sb.append("\n  renderer=FfmpegVideoRenderer")
            else -> sb.append("\n  decoders=[${decoders.joinToString { it.name }}]")
        }
        TramaLog.d(TAG, sb.toString())
    }

    private companion object {
        const val TAG = "IptvDecoderPolicy"

        fun intKey(mediaFormat: MediaFormat, key: String): String =
            if (mediaFormat.containsKey(key)) {
                runCatching { mediaFormat.getInteger(key).toString() }.getOrDefault("?")
            } else "—"

        fun colorInfoBrief(format: Format): String =
            format.colorInfo?.let {
                "sp${it.colorSpace}/tr${it.colorTransfer}/rg${it.colorRange}/luma${it.lumaBitdepth}"
            } ?: "null"

        /**
         * PRUEBA DIAGNÓSTICA V-6 — **CONCLUIDA, resultado NEGATIVO, desactivada**.
         *
         * (2026-08-31, Pixel 10 Pro, canal HLG HEVC Main10 10-bit) Pedir tone-mapping HDR→SDR al
         * decoder HW vía `KEY_COLOR_TRANSFER_REQUEST=SDR` **NO arregla** los artefactos: el
         * `android._dataspace` sigue en `260` (BT709) y la imagen pasa de "pantalla verde" a un
         * patrón de mosaico/tiling (posible AFBC leído como lineal) + `VPU reported error 0x20000`.
         * El fallo NO es del decoder ni de un flag: es cómo se configura la **Surface** (dataspace
         * / HDR metadata / modo HDR del display). LibVLC + HW en el mismo Google Streamer sí muestra
         * HDR correcto → su pipeline configura la superficie bien. Eso es el V-6 "de verdad"
         * (trabajo de superficie), no un flag del códec.
         *
         * `false` = desactivado. Se conserva el override [getMediaFormat] como hook para V-6.
         */
        const val FORCE_TONEMAP_HDR_TO_SDR = false
    }
}

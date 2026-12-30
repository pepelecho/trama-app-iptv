package com.trama.trama.player.iptv.decoder

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.SubtitleDecoderFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.trama.trama.player.iptv.AudioDelayProcessor
import com.trama.trama.player.iptv.video.HdrStartupTrace
import com.trama.trama.player.iptv.video.IptvVideoDecoderSelector
import com.trama.trama.player.iptv.video.VideoDecoderPreference
import com.trama.trama.player.iptv.video.VideoDecoderSessionBlocklist

/**
 * `RenderersFactory` del motor Media3 (`player/iptv`).
 *
 * ## Audio
 *  - `EXTENSION_RENDERER_MODE_ON`: MediaCodec es la vía principal; `DefaultRenderersFactory` añade
 *    `FfmpegAudioRenderer` (`:media3-ffmpeg`) al final y solo se usa si MediaCodec no soporta.
 *  - [IptvDecoderPolicy] (`MediaCodecSelector`): `audio/eac3` / `audio/eac3-joc` → sin MediaCodec
 *    → caen a FFmpeg. Resto de audio sin cambios.
 *
 * ## Vídeo
 *  - Se añade [IptvMediaCodecVideoRenderer], que aplica [IptvVideoDecoderSelector] **por `Format`**,
 *    device-agnóstico: HW si un decoder HW soporta el `Format`; SW MediaCodec si no; nunca por
 *    fabricante ni por canal. Sin flags globales.
 *  - V-5: se añade [FfmpegVideoRenderer] **después** del MediaCodec como ruta de compatibilidad.
 *    Solo entra si el selector devuelve `target=FFMPEG` (HW y SW MediaCodec no viables y la ruta
 *    FFmpeg es realmente compatible — H.264 8-bit SDR). Nunca es la ruta por defecto.
 *    Va envuelto en [IptvFfmpegVideoRenderer]: `supportsFormat` rechaza 10-bit/HDR para que el
 *    `TrackSelector` no se lo dé nunca aunque el MediaCodec diga `EXCEEDS_CAPABILITIES`.
 *  - No decide presentación HDR ni toca `ColorInfo`/Surface (eso es V-6).
 *
 * ## V-3
 *  - [sessionBlocklist] (opcional): el `VideoDecoderWatchdog` la rellena en runtime al confirmar un
 *    fallo duro del HW; [IptvVideoDecoderSelector] la consulta en la **re-preparación** para elegir
 *    `MEDIACODEC_SW`. Como `getDecoderInfos` se reevalúa en cada `prepare()`, no hace falta
 *    recrear la factory.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
class IptvRenderersFactory(
    context: Context,
    private val hdrTrace: HdrStartupTrace? = null,
    sessionBlocklist: VideoDecoderSessionBlocklist? = null,
    /** Preferencia de ruta de vídeo (`AUTO` en producción; el harness debug fuerza otras). */
    private val videoDecoderPreference: () -> VideoDecoderPreference = { VideoDecoderPreference.AUTO },
    /** Solo harness debug (V-5.1): simula "sin SW MediaCodec" para probar `HW → FFmpeg`. */
    private val debugSimulateNoMediaCodecSw: () -> Boolean = { false },
    /**
     * ¿Puede el pipeline de vídeo usar nuestro `FfmpegVideoRenderer`? Fuente de verdad:
     * [com.trama.trama.player.core.EngineDecodePolicy] (`true` solo en móvil; en TV `false` — regla
     * deliberada). El harness debug lo fuerza a `false` para ver el `c2.android.*` SW de referencia.
     * `false` ⇒ NO se añade el renderer FFmpeg de vídeo Y el selector ve `ffmpegSupportsFormat=false`.
     * NO afecta al audio FFmpeg (lo aporta `DefaultRenderersFactory` con `EXTENSION_RENDERER_MODE_ON`).
     */
    private val allowFfmpegVideo: () -> Boolean = { true },
    /** SUB-2: retraso de audio en µs (LibVLC: >0 audio más tarde). Se lee en cada muestra PCM. */
    private val audioDelayUsProvider: () -> Long = { 0L },
) : DefaultRenderersFactory(context) {

    private val videoDecoderSelector = IptvVideoDecoderSelector(sessionBlocklist)

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        setMediaCodecSelector(IptvDecoderPolicy())
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        out.add(
            IptvMediaCodecVideoRenderer(
                context = context,
                mediaCodecSelector = mediaCodecSelector,
                allowedJoiningTimeMs = allowedVideoJoiningTimeMs,
                eventHandler = eventHandler,
                eventListener = eventListener,
                maxDroppedFramesToNotify = MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
                videoDecoderSelector = videoDecoderSelector,
                hdrTrace = hdrTrace,
                videoDecoderPreference = videoDecoderPreference,
                debugSimulateNoMediaCodecSw = debugSimulateNoMediaCodecSw,
                allowFfmpegVideo = allowFfmpegVideo,
            )
        )
        // V-4: FfmpegVideoRenderer como ruta de COMPATIBILIDAD, después del MediaCodec. Solo se usa
        // si el MediaCodec renderer se declara incapaz para el Format (p. ej. target=FFMPEG del
        // selector → getDecoderInfos devuelve lista vacía). Si la .so no trae vídeo,
        // FfmpegLibrary.supportsFormat(video/*) = false y este renderer también se declara incapaz.
        //
        // El renderer FFmpeg de vídeo solo se añade si [allowFfmpegVideo] lo permite:
        //  - MÓVIL (Media3): sí — comportamiento de referencia, `Media3 + Software` → FFmpeg.
        //  - TV (Media3): NO — regla deliberada ([EngineDecodePolicy]); `Media3 + Software` en TV
        //    usa el decoder SW propio de Media3 (`c2.android.*`), sin nuestro FFmpeg de vídeo.
        //  - harness debug "sin FFmpeg": NO.
        // No toca `FfmpegVideoRenderer` ni el `.so`. No afecta al audio FFmpeg.
        if (allowFfmpegVideo()) {
            out.add(
                IptvFfmpegVideoRenderer(
                    /* context = */ context,
                    /* allowedJoiningTimeMs = */ allowedVideoJoiningTimeMs,
                    /* eventHandler = */ eventHandler,
                    /* eventListener = */ eventListener,
                    /* maxDroppedFramesToNotify = */ MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
                )
            )
        }
    }

    /**
     * SUB-1: `TextRenderer` con **decodificación legacy activada**. Por defecto Media3 1.11.0 solo
     * pinta subtítulos ya convertidos a `APPLICATION_MEDIA3_CUES` durante la extracción; con
     * [IptvExtractorsFactory] (que emite los samples de subtítulo en crudo, `FLAG_EMIT_RAW_SUBTITLE_DATA`)
     * y con formatos que el extractor no convierte (DVB, PGS, VobSub, CEA-608/708…), el renderer por
     * defecto lanzaría una excepción. Activando `experimentalSetLegacyDecodingEnabled(true)` el
     * `TextRenderer` decodifica en el momento de pintar vía `SubtitleDecoderFactory.DEFAULT`
     * (WebVTT/SRT/SSA/TTML/TX3G + PGS + VobSub + **DVB** + **CEA-608/708**). Cubre Live TV (DVB en
     * MPEG-TS) y VOD (pistas internas de MKV/MP4). No toca el extractor ni LibVLC.
     *
     * SUB-2: el subtitle delay **ya NO se aplica aquí**. Antes se envolvía el `SubtitleDecoderFactory`
     * para desplazar el instante de los cues, pero `TextRenderer` no lee un sample de subtítulo hasta
     * ~1 s antes de su timestamp original (`MAX_READ_AHEAD_DURATION_US`), así que un delay negativo
     * grande era imposible por esa vía. El desplazamiento pasó a
     * [com.trama.trama.player.iptv.source.SubtitleDelayMediaSource] (cambia el `timeUs` del sample
     * **antes** de `TextRenderer`). Aquí solo queda el `SubtitleDecoderFactory` estándar.
     */
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: android.os.Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        com.trama.trama.core.util.TramaLog.d("IptvSubs", "IPTV_SUBS buildTextRenderers: legacy=on (delay en SubtitleDelayMediaSource)")
        out.add(
            @Suppress("DEPRECATION")
            TextRenderer(output, outputLooper, SubtitleDecoderFactory.DEFAULT).apply {
                experimentalSetLegacyDecodingEnabled(true)
            }
        )
    }

    /**
     * SUB-2: inserta [AudioDelayProcessor] al principio de la cadena del `DefaultAudioSink`. El
     * `DefaultAudioProcessorChain(vararg)` conserva detrás el silence-skip y el Sonic de velocidad.
     */
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean
    ): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(AudioDelayProcessor(audioDelayUsProvider))
            )
            .build()
}

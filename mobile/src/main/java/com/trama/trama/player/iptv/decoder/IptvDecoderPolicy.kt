package com.trama.trama.player.iptv.decoder

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.trama.trama.core.util.TramaLog

/**
`MediaCodecSelector` del motor Media3 (`player/iptv`) — **solo audio**. Instancia por
reproductor (se crea en [IptvRenderersFactory]).
 *
### Audio — E-AC3 / E-AC3-JOC → FFmpeg
Para `audio/eac3` y `audio/eac3-joc` devuelve **lista vacía** de decoders MediaCodec → el
selector de pistas de ExoPlayer pasa a `FfmpegAudioRenderer` (`:media3-ffmpeg`). Verificado en
dispositivo. Resto de audio → [MediaCodecSelector.DEFAULT] sin cambios.

MPEG audio NO se fuerza a FFmpeg (probado y revertido 2026-10-03): el MP3 de Android (PVMP3)
resincroniza dentro del búfer y toleraba bloques MKV con tramas partidas que el decodificador
FFmpeg en crudo rechaza ("Invalid data"); forzarlo rompía películas que funcionaban. La tolerancia
a bloques mal partidos está en el extractor (`mkv/MpegAudioReframer`), no en el decodificador.
 *
### Vídeo
**Ya no se decide aquí.** Desde V-2 la selección de decoder de vídeo (HW/SW) la hace
[IptvMediaCodecVideoRenderer] con [com.trama.trama.player.iptv.video.IptvVideoDecoderSelector],
que sí ve el `Format` completo (profile/level/resolución/HDR). Este selector devuelve para vídeo
la lista por defecto de Media3.
 */
@OptIn(UnstableApi::class)
class IptvDecoderPolicy : MediaCodecSelector {

    private val logged = HashSet<String>()

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): List<MediaCodecInfo> {
        if (mimeType in FORCE_FFMPEG_AUDIO) {
            logOnce(mimeType, "$mimeType -> FFmpeg (MediaCodec HW excluido)")
            return emptyList()
        }

        val all = MediaCodecSelector.DEFAULT
            .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)

        if (MimeTypes.isAudio(mimeType)) {
            logOnce(mimeType, "$mimeType -> MediaCodec (${all.firstOrNull()?.name ?: "sin decoder"})")
        }
        return all
    }

    @Synchronized
    private fun logOnce(key: String, message: String) {
        if (logged.add(key)) {
            TramaLog.d(TAG, "IPTV_DECODER_POLICY: $message")
        }
    }

    private companion object {
        const val TAG = "IptvDecoderPolicy"

        /** MIME de audio que se fuerzan a FFmpeg SW excluyendo el decoder MediaCodec/HW. */
        val FORCE_FFMPEG_AUDIO: Set<String> = setOf(
            MimeTypes.AUDIO_E_AC3,     // "audio/eac3"
            MimeTypes.AUDIO_E_AC3_JOC, // "audio/eac3-joc"
        )
    }
}

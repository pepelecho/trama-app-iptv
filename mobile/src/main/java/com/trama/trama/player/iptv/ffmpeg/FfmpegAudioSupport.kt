package com.trama.trama.player.iptv.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import com.trama.trama.core.util.TramaLog

/**
 * Diagnóstico del decoder de audio FFmpeg del motor Media3 (módulo `:media3-ffmpeg`).
 *
 * Consulta las APIs REALES de Media3 1.11.0 ([FfmpegLibrary]) — no simula nada:
 *  - [FfmpegLibrary.isAvailable]: la `libffmpegJNI.so` se carga.
 *  - [FfmpegLibrary.getVersion]: identificador de `libavcodec`.
 *  - [FfmpegLibrary.supportsFormat]: por cada MIME de audio, si el build compilado trae el decoder.
 *
 * `isAvailable()` solo es `true` en un dispositivo/emulador con la `.so` vendorizada en
 * `media3-ffmpeg/src/main/jniLibs/<abi>/`. En JVM y sin la `.so` es `false` (no lanza).
 * No influye en la reproducción: es puramente lectura.
 */
@OptIn(UnstableApi::class)
object FfmpegAudioSupport {

    /** Etiqueta legible + MIME de Media3, en el orden de la lista de códecs pedida para IPTV. */
    private val AUDIO_CODECS: List<Pair<String, String>> = listOf(
        "AAC" to MimeTypes.AUDIO_AAC,
        "AC3" to MimeTypes.AUDIO_AC3,
        "E-AC3" to MimeTypes.AUDIO_E_AC3,
        "E-AC3 JOC" to MimeTypes.AUDIO_E_AC3_JOC,
        "MP3" to MimeTypes.AUDIO_MPEG,
        "Opus" to MimeTypes.AUDIO_OPUS,
        "Vorbis" to MimeTypes.AUDIO_VORBIS,
        "FLAC" to MimeTypes.AUDIO_FLAC,
        "ALAC" to MimeTypes.AUDIO_ALAC,
        "DTS" to MimeTypes.AUDIO_DTS,
        "DTS-HD" to MimeTypes.AUDIO_DTS_HD,
        "TrueHD" to MimeTypes.AUDIO_TRUEHD,
        "AMR-NB" to MimeTypes.AUDIO_AMR_NB,
        "AMR-WB" to MimeTypes.AUDIO_AMR_WB,
        "G.711 A-law" to MimeTypes.AUDIO_ALAW,
        "G.711 mu-law" to MimeTypes.AUDIO_MLAW,
    )

    data class CodecStatus(val label: String, val mimeType: String, val supported: Boolean)

    data class Report(
        val libraryAvailable: Boolean,
        val version: String?,
        val codecs: List<CodecStatus>
    )

    fun report(): Report {
        val available = FfmpegLibrary.isAvailable()
        val version = FfmpegLibrary.getVersion()
        val codecs = AUDIO_CODECS.map { (label, mime) ->
            CodecStatus(
                label = label,
                mimeType = mime,
                supported = available && FfmpegLibrary.supportsFormat(mime)
            )
        }
        return Report(libraryAvailable = available, version = version, codecs = codecs)
    }

    fun logReport(tag: String = TAG) {
        val r = report()
        TramaLog.d(tag, "FFmpeg library available: ${r.libraryAvailable}")
        TramaLog.d(tag, "FFmpeg version: ${r.version ?: "n/a"}")
        r.codecs.forEach { TramaLog.d(tag, "  ${it.label}: ${it.supported}") }
    }

    private const val TAG = "FfmpegAudioSupport"
}

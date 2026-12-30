package com.trama.media

import com.trama.trama.core.util.TramaLog
import com.trama.trama.ffmpegmin.TramaFfmpeg
import java.io.File

/**
 * Duración de un fichero de grabación ya finalizado.
 *
 * Antes: `ffprobe -hide_banner -v error -show_entries format=duration ...` (ffmpeg-kit).
 * Ahora: [TramaFfmpeg.probe] (`:ffmpegmin`), que lee `AVFormatContext.duration` — exactamente
 * la misma fuente que `format=duration`.
 *
 * Contrato conservado: devuelve los segundos (`> 0`) o `null` cuando no se puede determinar
 * (fichero ilegible, o contenedor sin duración). **Sin fallback a ffmpeg-kit.**
 */
object FfmpegStreamProbe {

    private const val TAG = "FfmpegStreamProbe"

    fun probeFileDurationSeconds(file: File): Double? {
        if (!file.exists() || file.length() <= 0L) return null

        val probe = try {
            TramaFfmpeg.probe(file)
        } catch (error: Throwable) {
            TramaLog.w(TAG, "FFMPEGMIN_ERROR probe duración: ${error.message}", error)
            null
        }
        val seconds = probe?.durationSeconds?.takeIf { it > 0.0 }
        TramaLog.d(
            TAG,
            "FFMPEGMIN_PROBE ${file.name} (${file.length()} bytes) " +
                "available=${TramaFfmpeg.isAvailable()} format=${probe?.format} duración=${seconds}s"
        )
        return seconds
    }
}

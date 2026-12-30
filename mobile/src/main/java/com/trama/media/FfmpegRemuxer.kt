package com.trama.media

import com.trama.trama.core.util.TramaLog
import com.trama.trama.ffmpegmin.TramaFfmpeg
import java.io.File
import java.io.IOException

/**
 * Remux `-c copy` a MPEG-TS del `.ts` crudo de una grabación HLS.
 *
 * Antes lo hacía ffmpeg-kit (`ffmpeg -hide_banner -y -i in -map 0 -c copy -f mpegts out`);
 * ahora lo hace [TramaFfmpeg] (módulo `:ffmpegmin` — `libtramaffmpeg.so`, FFmpeg n9.0.1
 * estático, cero códec / cero red).
 *
 * El contrato externo NO cambia: [remuxToMpegTs] deja [outputFile] escrito en caso de éxito y
 * lanza [IOException] en caso de fallo. **Sin fallback a ffmpeg-kit**: si `:ffmpegmin` falla,
 * el error se propaga y queda en el log con el marcador `FFMPEGMIN_ERROR`, para poder validar
 * que la migración funciona de verdad.
 */
object FfmpegRemuxer {

    private const val TAG = "FfmpegRemuxer"

    fun remuxToMpegTs(inputFile: File, outputFile: File) {
        require(inputFile.exists() && inputFile.length() > 0L) {
            "No hay datos HLS para remuxear"
        }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) {
            outputFile.delete()
        }

        TramaLog.d(
            TAG,
            "FFMPEGMIN_REMUX_START HLS → MPEG-TS (${inputFile.length()} bytes) available=${TramaFfmpeg.isAvailable()}"
        )
        try {
            TramaFfmpeg.remuxToMpegTs(inputFile, outputFile)
        } catch (error: IOException) {
            TramaLog.w(TAG, "FFMPEGMIN_ERROR remux falló: ${error.message}", error)
            throw error
        }
        if (!outputFile.exists() || outputFile.length() <= 0L) {
            throw IOException("Remux no produjo salida válida")
        }
        TramaLog.d(TAG, "FFMPEGMIN_REMUX_SUCCESS ${outputFile.length()} bytes")
    }
}

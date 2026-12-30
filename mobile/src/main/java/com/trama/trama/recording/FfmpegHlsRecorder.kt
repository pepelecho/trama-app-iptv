package com.trama.trama.recording

import android.content.Context
import com.trama.media.FfmpegRemuxer
import com.trama.media.HlsStreamRecorder
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.OutputStream

class FfmpegHlsRecorder {

    data class HlsRecordOutcome(
        val recordedDurationSec: Double
    )

    suspend fun record(
        context: Context,
        mediaPlaylistUrl: String,
        userAgent: String?,
        output: OutputStream,
        stopAtEpochMs: Long?,
        cancelled: () -> Boolean
    ): Result<HlsRecordOutcome> {
        val rawFile = File(context.cacheDir, RAW_FILE_NAME)
        val remuxFile = File(context.cacheDir, REMUX_FILE_NAME)
        rawFile.delete()
        remuxFile.delete()

        var recordedDurationSec = 0.0

        return try {
            TramaLog.d(TAG, "Paso 1/2: descarga HLS (OkHttp)")
            rawFile.outputStream().buffered().use { rawOut ->
                val hlsResult = HlsStreamRecorder.record(
                    output = rawOut,
                    mediaPlaylistUrl = mediaPlaylistUrl,
                    userAgent = userAgent,
                    stopAtEpochMs = stopAtEpochMs,
                    cancelled = cancelled
                )
                recordedDurationSec = hlsResult.recordedDurationSec
                TramaLog.d(
                    TAG,
                    "HLS descargado: ${hlsResult.segmentCount} segmentos, " +
                        "${"%.1f".format(hlsResult.recordedDurationSec)}s"
                )
            }

            if (cancelled()) {
                TramaLog.d(TAG, "Detención manual: copiando TS sin remux FFmpeg")
                copyRawToOutput(rawFile, output)
                return Result.success(HlsRecordOutcome(recordedDurationSec))
            }

            remuxAndCopy(rawFile, remuxFile, output)
            Result.success(HlsRecordOutcome(recordedDurationSec))
        } catch (_: CancellationException) {
            TramaLog.d(TAG, "Grabación HLS cancelada; copiando TS parcial sin remux")
            runCatching { copyRawToOutput(rawFile, output) }
            Result.success(HlsRecordOutcome(recordedDurationSec))
        } catch (error: Exception) {
            if (rawFile.exists() && rawFile.length() > 0L) {
                runCatching {
                    if (cancelled()) {
                        copyRawToOutput(rawFile, output)
                    } else {
                        remuxAndCopy(rawFile, remuxFile, output)
                    }
                    return Result.success(HlsRecordOutcome(recordedDurationSec))
                }
            }
            TramaLog.e(TAG, "Error en grabación HLS", error)
            Result.failure(error)
        } finally {
            rawFile.delete()
            remuxFile.delete()
        }
    }

    private fun copyRawToOutput(rawFile: File, output: OutputStream) {
        if (!rawFile.exists() || rawFile.length() <= 0L) return
        rawFile.inputStream().buffered().use { input ->
            input.copyTo(output)
        }
        output.flush()
    }

    private fun remuxAndCopy(rawFile: File, remuxFile: File, output: OutputStream) {
        if (!rawFile.exists() || rawFile.length() <= 0L) return
        TramaLog.d(TAG, "Paso 2/2: remux FFmpeg (-map 0 -c copy -f mpegts)")
        FfmpegRemuxer.remuxToMpegTs(rawFile, remuxFile)
        remuxFile.inputStream().buffered().use { input ->
            input.copyTo(output)
        }
        output.flush()
    }

    companion object {
        private const val TAG = "FfmpegHlsRecorder"
        private const val RAW_FILE_NAME = "recording_hls_raw.ts"
        private const val REMUX_FILE_NAME = "recording_hls_remux.ts"
    }
}

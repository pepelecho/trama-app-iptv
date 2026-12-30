package com.trama.trama.recording

import com.trama.trama.core.util.TramaLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class RecordingStreamFormat {
    TS,
    M3U8
}

data class ResolvedRecordingStream(
    val url: String,
    val format: RecordingStreamFormat
)

object RecordingStreamUrlResolver {

    private const val TAG = "RecordingStreamUrlResolver"
    private const val PROBE_BYTES = 4096

    private val probeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("recorder-probe"))
        .build()

    fun resolve(
        url: String,
        userAgent: String? = null
    ): ResolvedRecordingStream? {
        val candidate = url.trim()
        if (candidate.isBlank()) return null

        probeFormat(candidate, userAgent)?.let { probed ->
            TramaLog.d(TAG, "Probe OK: $candidate -> $probed")
            return ResolvedRecordingStream(candidate, probed)
        }

        if (looksLikeM3u8(candidate)) {
            TramaLog.d(TAG, "Fallback heurístico m3u8: $candidate")
            return ResolvedRecordingStream(candidate, RecordingStreamFormat.M3U8)
        }

        if (looksLikeTs(candidate)) {
            TramaLog.d(TAG, "Fallback heurístico TS: $candidate")
            return ResolvedRecordingStream(candidate, RecordingStreamFormat.TS)
        }

        TramaLog.w(TAG, "URL no compatible: $candidate")
        return null
    }

    private fun probeFormat(url: String, userAgent: String?): RecordingStreamFormat? {
        return try {
            val requestBuilder = Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-${PROBE_BYTES - 1}")
            if (!userAgent.isNullOrBlank()) {
                requestBuilder.header("User-Agent", userAgent)
            }
            probeClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    return null
                }
                val body = response.body ?: return null
                
                // Leemos solo los bytes necesarios para evitar colgarse en streams infinitos
                // si el servidor ignora el header Range.
                val buffer = ByteArray(PROBE_BYTES)
                val bytesRead = body.byteStream().use { input ->
                    var total = 0
                    while (total < PROBE_BYTES) {
                        val read = input.read(buffer, total, PROBE_BYTES - total)
                        if (read == -1) break
                        total += read
                    }
                    total
                }
                
                if (bytesRead == 0) return null
                val bytes = if (bytesRead == PROBE_BYTES) buffer else buffer.copyOf(bytesRead)
                detectFormatFromBytes(bytes)
            }
        } catch (_: Exception) {
            // Silencioso, es normal que falle por timeout o rechazo de Range en algunos servidores
            null
        }
    }

    internal fun detectFormatFromBytes(bytes: ByteArray): RecordingStreamFormat? {
        if (bytes.isEmpty()) return null

        val preview = bytes.toString(Charsets.UTF_8).trimStart()
        if (preview.startsWith("#EXTM3U") ||
            preview.contains("#EXT-X-STREAM-INF") ||
            preview.contains("#EXTINF:")
        ) {
            return RecordingStreamFormat.M3U8
        }

        if (bytes[0] == MPEG_TS_SYNC_BYTE) {
            return RecordingStreamFormat.TS
        }

        val packetSize = MPEG_TS_PACKET_SIZE
        if (bytes.size >= packetSize) {
            // Buscamos el sync byte en los primeros paquetes por si hay basura inicial (ej. metadata)
            for (offset in 0 until minOf(bytes.size - 1, packetSize * 3)) {
                if (bytes[offset] == MPEG_TS_SYNC_BYTE) {
                    return RecordingStreamFormat.TS
                }
            }
        }

        return null
    }

    private fun looksLikeTs(url: String): Boolean =
        url.contains(".ts", ignoreCase = true) && !url.contains(".m3u8", ignoreCase = true)

    private fun looksLikeM3u8(url: String): Boolean =
        url.contains(".m3u8", ignoreCase = true)

    private const val MPEG_TS_SYNC_BYTE = 0x47.toByte()
    private const val MPEG_TS_PACKET_SIZE = 188
}

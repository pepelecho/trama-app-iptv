package com.trama.media

import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

object HlsStreamRecorder {

    private const val TAG = "HlsStreamRecorder"

    data class RecordResult(
        val segmentCount: Int,
        val recordedDurationSec: Double,
        val bytesWritten: Long,
        val mediaPlaylistUrl: String
    )

    suspend fun record(
        output: OutputStream,
        mediaPlaylistUrl: String,
        userAgent: String? = null,
        stopAtEpochMs: Long? = null,
        cancelled: () -> Boolean = { false }
    ): RecordResult {
        TramaLog.d(TAG, "Inicio grabación HLS en tiempo real: $mediaPlaylistUrl")

        val startedAtMs = System.currentTimeMillis()
        val maxDurationSec = stopAtEpochMs?.let { (it - startedAtMs).coerceAtLeast(0) / 1000.0 }
        val referenceBases = listOf(mediaPlaylistUrl)
        val downloaded = LinkedHashSet<String>()
        var recordedDuration = 0.0
        var segmentCount = 0

        val sink = output as? BufferedOutputStream ?: BufferedOutputStream(output, 64 * 1024)

        try {
            while (currentCoroutineContext().isActive && !cancelled()) {
                if (shouldStop(cancelled, stopAtEpochMs, maxDurationSec, recordedDuration)) {
                    TramaLog.d(TAG, "Fin por límite de tiempo")
                    break
                }

                val playlist = try {
                    fetchMediaPlaylist(mediaPlaylistUrl, userAgent)
                } catch (e: Exception) {
                    TramaLog.w(TAG, "Error recuperando playlist: ${e.message}. Reintentando...")
                    waitOrCancel(2000, cancelled)
                    continue
                }

                if (playlist.segments.isEmpty()) {
                    TramaLog.w(TAG, "Playlist sin segmentos (#EXTINF), reintentando...")
                } else if (segmentCount == 0) {
                    TramaLog.d(
                        TAG,
                        "Playlist con ${playlist.segments.size} segmentos, pendientes=${playlist.segments.count { it.reference !in downloaded }}"
                    )
                }

                var newSegmentInPass = false
                for (segment in playlist.segments) {
                    if (!currentCoroutineContext().isActive || cancelled()) break
                    if (shouldStop(cancelled, stopAtEpochMs, maxDurationSec, recordedDuration)) break
                    if (segment.reference in downloaded) continue
                    if (maxDurationSec != null &&
                        recordedDuration + segment.durationSec > maxDurationSec + 0.25
                    ) {
                        continue
                    }

                    try {
                        val segmentUrl = downloadSegmentWithFallback(
                            referenceBases = referenceBases,
                            reference = segment.reference,
                            userAgent = userAgent,
                            referer = mediaPlaylistUrl,
                            output = sink,
                            cancelled = cancelled
                        )
                        downloaded.add(segment.reference)
                        recordedDuration += segment.durationSec
                        segmentCount++
                        newSegmentInPass = true
                        withContext(Dispatchers.IO) {
                            sink.flush()
                        }
                        TramaLog.d(TAG, "Segmento $segmentCount OK: $segmentUrl")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        TramaLog.w(TAG, "Segmento fallido ${segment.reference}: ${e.message}")
                    }
                }

                if (playlist.hasEndList) {
                    TramaLog.d(TAG, "Playlist VOD completada")
                    break
                }
                if (!newSegmentInPass) {
                    waitOrCancel(playlist.pollIntervalMs, cancelled)
                }
            }
        } finally {
            runCatching { sink.flush() }
        }

        TramaLog.d(
            TAG,
            "HLS finalizado: segmentos=$segmentCount duración=${"%.1f".format(recordedDuration)}s"
        )

        if (segmentCount == 0 && !cancelled()) {
            throw IOException("No se descargó ningún segmento HLS válido desde $mediaPlaylistUrl")
        }

        return RecordResult(
            segmentCount = segmentCount,
            recordedDurationSec = recordedDuration,
            bytesWritten = 0L,
            mediaPlaylistUrl = mediaPlaylistUrl
        )
    }

    private suspend fun waitOrCancel(totalMs: Long, cancelled: () -> Boolean) {
        var waited = 0L
        while (waited < totalMs && currentCoroutineContext().isActive && !cancelled()) {
            val step = minOf(200L, totalMs - waited)
            delay(step)
            waited += step
        }
    }

    private fun shouldStop(
        cancelled: () -> Boolean,
        stopAtEpochMs: Long?,
        maxDurationSec: Double?,
        recordedDuration: Double
    ): Boolean {
        if (cancelled()) return true
        if (stopAtEpochMs != null && System.currentTimeMillis() >= stopAtEpochMs) return true
        if (maxDurationSec != null && recordedDuration >= maxDurationSec) return true
        return false
    }

    private fun fetchMediaPlaylist(mediaPlaylistUrl: String, userAgent: String?): MediaPlaylist {
        val body = HlsUrlResolver.fetchText(mediaPlaylistUrl, userAgent)
        val segments = mutableListOf<Segment>()
        var pendingDuration: Double? = null
        var targetDuration = 6.0
        var hasEndList = false

        for (line in body.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("#EXT-X-TARGETDURATION:") ->
                    targetDuration = trimmed.substringAfter(":").trim().toDoubleOrNull() ?: targetDuration
                trimmed.startsWith("#EXT-X-ENDLIST") ->
                    hasEndList = true
                trimmed.startsWith("#EXTINF:") -> {
                    val durationStr = trimmed.substringAfter(":").substringBefore(",").trim()
                    pendingDuration = durationStr.toDoubleOrNull()
                }
                trimmed.isNotEmpty() && !trimmed.startsWith("#") && pendingDuration != null -> {
                    segments.add(Segment(reference = trimmed, durationSec = pendingDuration))
                    pendingDuration = null
                }
            }
        }

        return MediaPlaylist(
            segments = segments,
            hasEndList = hasEndList,
            pollIntervalMs = (targetDuration * 1000).toLong().coerceIn(1000L, 10_000L)
        )
    }

    private fun downloadSegmentWithFallback(
        referenceBases: List<String>,
        reference: String,
        userAgent: String?,
        referer: String?,
        output: OutputStream,
        cancelled: () -> Boolean
    ): String {
        val candidates = HlsUrlResolver.buildReferenceCandidates(referenceBases, reference)
        var lastError: IOException? = null
        for (url in candidates) {
            try {
                downloadSegmentTo(url, userAgent, referer, output, cancelled)
                return url
            } catch (error: IOException) {
                TramaLog.w(TAG, "Segmento falló ($url): ${error.message}")
                lastError = error
            }
        }
        throw lastError ?: IOException("No se pudo descargar segmento $reference")
    }

    private fun downloadSegmentTo(
        url: String,
        userAgent: String?,
        referer: String?,
        output: OutputStream,
        cancelled: () -> Boolean
    ) {
        val requestBuilder = Request.Builder().url(url)
        if (!userAgent.isNullOrBlank()) {
            requestBuilder.header("User-Agent", userAgent)
        }
        if (!referer.isNullOrBlank()) {
            requestBuilder.header("Referer", referer)
        }
        client.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} ($url)")
            }
            val body = response.body ?: throw IOException("Cuerpo vacío ($url)")
            body.byteStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    if (cancelled()) {
                        throw CancellationException("Grabación cancelada")
                    }
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("recorder-hls"))
        .build()

    private data class Segment(
        val reference: String,
        val durationSec: Double
    )

    private data class MediaPlaylist(
        val segments: List<Segment>,
        val hasEndList: Boolean,
        val pollIntervalMs: Long
    )
}

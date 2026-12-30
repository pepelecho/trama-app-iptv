package com.trama.trama.recording

import com.trama.media.HlsUrlResolver
import com.trama.media.StreamEntryResolver
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity

/**
 * Determina, ANTES de grabar, el formato de un canal (TS directo vs HLS) y la URL concreta a
 * grabar.
 *
 * 100% Kotlin: HTTP con OkHttp ([HlsUrlResolver]) + heurística de bytes
 * ([RecordingStreamUrlResolver.detectFormatFromBytes]) + resolución de CDN
 * ([StreamEntryResolver]). Ya NO usa ffprobe — la información que aportaba (`inputFormat`,
 * `isHls`, URLs abiertas) sobre un snapshot LOCAL era la misma que se obtiene de los bytes y
 * del cuerpo de la respuesta. Ver FASE C de la migración ffmpeg-kit → ffmpegmin.
 */
object RecordingEntryProbe {

    private const val TAG = "RecordingEntryProbe"
    private const val SNAPSHOT_MAX_BYTES = 512 * 1024

    data class ProbedEntry(
        val format: RecordingStreamFormat,
        val recordingUrl: String,
        val source: String
    )

    fun probe(entryUrl: String, userAgent: String?): ProbedEntry? =
        runCatching { probeInternal(entryUrl, userAgent) }
            .getOrElse { error ->
                TramaLog.w(TAG, "Error comprobando URL de grabación: ${error.message}", error)
                null
            }

    fun probeEntity(entity: ScheduledRecordingEntity): ProbedEntry? {
        val candidates = buildList {
            add(entity.streamUrl)
            addAll(entity.alternativesList())
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        for (url in candidates) {
            probe(url, entity.userAgent)?.let { return it }
        }
        return null
    }

    private fun probeInternal(entryUrl: String, userAgent: String?): ProbedEntry? {
        val trimmedUrl = entryUrl.trim()
        if (trimmedUrl.isBlank()) return null

        TramaLog.d(TAG, "Probe previo a grabación: $trimmedUrl")

        val fetch = HlsUrlResolver.fetchBytesWithRedirect(trimmedUrl, userAgent, SNAPSHOT_MAX_BYTES)
        val bodyPreview = fetch.bytes.toString(Charsets.UTF_8).trimStart()

        // ¿Entrada HLS? Equivale a la antigua `ffprobe.isHls`: el cuerpo es (o contiene) una
        // playlist, o los bytes/URL lo delatan. ffprobe usaba además la extensión .m3u8 de la
        // URL como pista (fijaba esa extensión al snapshot) — de ahí el último término.
        val isHlsEntry = HlsUrlResolver.isValidPlaylist(bodyPreview) ||
            HlsUrlResolver.isMasterPlaylist(bodyPreview) ||
            HlsUrlResolver.isMediaPlaylist(bodyPreview) ||
            RecordingStreamUrlResolver.detectFormatFromBytes(fetch.bytes) == RecordingStreamFormat.M3U8 ||
            trimmedUrl.contains(".m3u8", ignoreCase = true)

        if (isHlsEntry) {
            return runCatching {
                val resolved = StreamEntryResolver.resolve(trimmedUrl, userAgent)
                ProbedEntry(
                    format = RecordingStreamFormat.M3U8,
                    recordingUrl = resolved.mediaPlaylistUrl,
                    source = "kotlin-hls-${resolved.source}"
                )
            }.getOrElse { error ->
                TramaLog.w(TAG, "Resolución HLS fallida: ${error.message}")
                null
            }
        }

        // ¿Entrada TS directa? Equivale a la antigua `ffprobe.inputFormat == "mpegts"`: el
        // detector de bytes ve el sync byte 0x47 del MPEG-TS. La URL .ts es una pista extra
        // (misma heurística que RecordingStreamUrlResolver.looksLikeTs).
        val isTsEntry = RecordingStreamUrlResolver.detectFormatFromBytes(fetch.bytes) == RecordingStreamFormat.TS ||
            (trimmedUrl.contains(".ts", ignoreCase = true) && !trimmedUrl.contains(".m3u8", ignoreCase = true))

        if (isTsEntry) {
            // URL a grabar: la final tras redirecciones si cambió, si no la original. (Antes se
            // prefería una URL http que ffprobe hubiera "abierto"; sobre un snapshot LOCAL
            // ffprobe nunca abría la URL de un segmento TS, así que esa rama casi nunca aplicaba
            // y el fallback ya era exactamente este.)
            val tsUrl = fetch.finalUrl.takeIf { fetch.wasRedirected && it != trimmedUrl } ?: trimmedUrl
            TramaLog.d(TAG, "Stream TS confirmado: $tsUrl")
            return ProbedEntry(
                format = RecordingStreamFormat.TS,
                recordingUrl = tsUrl,
                source = "kotlin-ts"
            )
        }

        TramaLog.w(TAG, "No se identificó formato compatible para $trimmedUrl")
        return null
    }
}

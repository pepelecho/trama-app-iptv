package com.trama.media

import com.trama.trama.core.util.TramaLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

object HlsUrlResolver {

    private const val TAG = "HlsUrlResolver"

    data class FetchResult(
        val requestedUrl: String,
        val finalUrl: String,
        val body: String
    ) {
        val wasRedirected: Boolean
            get() = finalUrl != requestedUrl
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("hls-resolver"))
        .build()

    fun fetchWithRedirect(url: String, userAgent: String?): FetchResult {
        val requestBuilder = Request.Builder().url(url)
        if (!userAgent.isNullOrBlank()) {
            requestBuilder.header("User-Agent", userAgent)
        }
        return client.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} al obtener $url")
            }
            val body = response.body?.string() ?: throw IOException("Respuesta vacía de $url")
            if (body.isBlank()) throw IOException("Cuerpo vacío de $url")
            FetchResult(
                requestedUrl = url,
                finalUrl = response.request.url.toString(),
                body = body
            )
        }
    }

    fun buildReferenceCandidates(baseUrls: List<String>, reference: String): List<String> {
        val trimmedRef = reference.trim()
        if (trimmedRef.startsWith("http://", ignoreCase = true) ||
            trimmedRef.startsWith("https://", ignoreCase = true)
        ) {
            return listOf(trimmedRef)
        }

        val candidates = linkedSetOf<String>()
        for (base in baseUrls.map { it.trim() }.filter { it.isNotBlank() }) {
            try {
                candidates.add(URI(base).resolve(trimmedRef).toString())
            } catch (e: Exception) {
                TramaLog.w(TAG, "Error resolviendo URI $trimmedRef con base $base: ${e.message}")
            }

            val lastSlash = base.lastIndexOf('/')
            if (lastSlash != -1) {
                val baseDir = base.substring(0, lastSlash)
                candidates.add("$baseDir/${trimmedRef.trimStart('/')}")
            }

            candidates.add(base.replace(Regex("[^/]+$"), trimmedRef.trimStart('/')))
        }
        return candidates.toList()
    }

    fun fetchText(url: String, userAgent: String?): String =
        fetchWithRedirect(url, userAgent).body

    data class FetchBytesResult(
        val requestedUrl: String,
        val finalUrl: String,
        val bytes: ByteArray
    ) {
        val wasRedirected: Boolean
            get() = finalUrl != requestedUrl

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as FetchBytesResult

            if (requestedUrl != other.requestedUrl) return false
            if (finalUrl != other.finalUrl) return false
            if (!bytes.contentEquals(other.bytes)) return false
            if (wasRedirected != other.wasRedirected) return false

            return true
        }

        override fun hashCode(): Int {
            var result = requestedUrl.hashCode()
            result = 31 * result + finalUrl.hashCode()
            result = 31 * result + bytes.contentHashCode()
            result = 31 * result + wasRedirected.hashCode()
            return result
        }
    }

    fun fetchBytesWithRedirect(
        url: String,
        userAgent: String?,
        maxBytes: Int
    ): FetchBytesResult {
        val requestBuilder = Request.Builder().url(url).get()
        if (!userAgent.isNullOrBlank()) {
            requestBuilder.header("User-Agent", userAgent)
        }
        return client.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} al obtener $url")
            }
            val body = response.body ?: throw IOException("Respuesta vacía de $url")
            val buffer = ByteArray(maxBytes)
            val bytesRead = body.byteStream().use { input ->
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buffer, total, maxBytes - total)
                    if (read == -1) break
                    total += read
                }
                total
            }
            if (bytesRead == 0) throw IOException("Cuerpo vacío de $url")
            FetchBytesResult(
                requestedUrl = url,
                finalUrl = response.request.url.toString(),
                bytes = if (bytesRead == maxBytes) buffer else buffer.copyOf(bytesRead)
            )
        }
    }

    fun hostOf(url: String): String? =
        runCatching { URI(url).host?.lowercase() }.getOrNull()

    fun isExternalUrl(baseUrl: String, candidateUrl: String): Boolean {
        val baseHost = hostOf(baseUrl) ?: return true
        val candidateHost = hostOf(candidateUrl) ?: return false
        return candidateHost != baseHost
    }

    fun selectBestVariant(body: String): String {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var selectedVariant: String? = null
        var bestBandwidth = -1

        for (index in lines.indices) {
            val line = lines[index]
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue

            var variantLine: String? = null
            for (j in index + 1 until lines.size) {
                val candidate = lines[j]
                if (!candidate.startsWith("#")) {
                    variantLine = candidate
                    break
                }
            }

            if (variantLine == null) continue

            val bandwidth = Regex("BANDWIDTH=(\\d+)")
                .find(line)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
                ?: 0

            if (bandwidth >= bestBandwidth) {
                bestBandwidth = bandwidth
                selectedVariant = variantLine
            }
        }

        return selectedVariant ?: throw IOException("Playlist maestro sin variantes válidas")
    }

    fun isMasterPlaylist(body: String): Boolean =
        body.contains("#EXT-X-STREAM-INF")

    fun isMediaPlaylist(body: String): Boolean =
        body.contains("#EXTINF:") || body.contains("#EXT-X-TARGETDURATION")

    fun isValidPlaylist(body: String): Boolean =
        body.trimStart().startsWith("#EXTM3U")

    fun extractHttpUrls(text: String): List<String> =
        Regex("""https?://[^\s"'<>]+""")
            .findAll(text)
            .map { it.value.trim().trimEnd(',') }
            .distinct()
            .toList()

    /**
     * Sigue master → variant hasta obtener una media playlist con segmentos (#EXTINF).
     */
    fun ensureMediaPlaylistUrl(
        startUrl: String,
        userAgent: String?,
        depth: Int = 0
    ): String {
        if (depth > 4) {
            throw IOException("Demasiados niveles de playlist HLS en $startUrl")
        }

        val fetch = fetchWithRedirect(startUrl, userAgent)
        TramaLog.d(
            TAG,
            "ensureMediaPlaylist depth=$depth url=${fetch.finalUrl} master=${isMasterPlaylist(fetch.body)} media=${isMediaPlaylist(fetch.body)}"
        )

        if (isMediaPlaylist(fetch.body) && !isMasterPlaylist(fetch.body)) {
            return fetch.finalUrl
        }

        if (!isMasterPlaylist(fetch.body)) {
            throw IOException("URL HLS no reconocida como master ni media: ${fetch.finalUrl}")
        }

        val variantRef = selectBestVariant(fetch.body)
        val nextUrl = if (variantRef.startsWith("http://", ignoreCase = true) ||
            variantRef.startsWith("https://", ignoreCase = true)
        ) {
            variantRef
        } else {
            buildReferenceCandidates(listOf(fetch.finalUrl, startUrl), variantRef).first()
        }

        TramaLog.d(TAG, "Master ${fetch.finalUrl} -> variante $nextUrl")
        return ensureMediaPlaylistUrl(nextUrl, userAgent, depth + 1)
    }
}

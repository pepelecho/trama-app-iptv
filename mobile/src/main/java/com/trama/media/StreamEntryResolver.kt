package com.trama.media

import com.trama.trama.core.util.TramaLog
import java.io.IOException

object StreamEntryResolver {

    private const val TAG = "StreamEntryResolver"

    data class ResolvedEntry(
        val entryUrl: String,
        val mediaPlaylistUrl: String,
        val source: String
    )

    fun resolve(
        entryUrl: String,
        userAgent: String?
    ): ResolvedEntry {
        TramaLog.d(TAG, "Resolviendo proxy: $entryUrl")

        val fetch = HlsUrlResolver.fetchWithRedirect(entryUrl, userAgent)
        TramaLog.d(
            TAG,
            "GET entry finalUrl=${fetch.finalUrl} redirected=${fetch.wasRedirected} bytes=${fetch.body.length}"
        )

        val rawMediaUrl = when {
            fetch.wasRedirected &&
                fetch.finalUrl.contains(".m3u8", ignoreCase = true) &&
                HlsUrlResolver.isExternalUrl(entryUrl, fetch.finalUrl) -> {
                TramaLog.d(TAG, "Candidato por redirect: ${fetch.finalUrl}")
                fetch.finalUrl
            }

            else -> {
                // Antes: snapshot local del cuerpo + `ffprobe -i <snapshot>`. Sobre un fichero
                // local, ffprobe solo podía abrir (y por tanto listar en el log verbose) URLs
                // .m3u8 ABSOLUTAS ya presentes como texto en el cuerpo, y mediaPlaylistUrl()
                // devolvía la última (prefiriendo "_1"). mediaPlaylistUrlFromBody() hace
                // exactamente eso, sin subproceso ni fichero temporal.
                mediaPlaylistUrlFromBody(fetch.body)?.let { url ->
                    TramaLog.d(TAG, "Candidato vía URL .m3u8 en el cuerpo: $url")
                    url
                } ?: findExternalMediaPlaylist(entryUrl, fetch.body)?.let { url ->
                    TramaLog.d(TAG, "Candidato vía URL externa en cuerpo: $url")
                    url
                } ?: resolveFromPlaylistBody(entryUrl, fetch.finalUrl, fetch.body)?.mediaPlaylistUrl
                    ?: throw IOException("No se pudo resolver CDN desde $entryUrl")
            }
        }

        val mediaPlaylistUrl = HlsUrlResolver.ensureMediaPlaylistUrl(rawMediaUrl, userAgent)
        TramaLog.d(TAG, "Media playlist final: $mediaPlaylistUrl")
        return ResolvedEntry(entryUrl, mediaPlaylistUrl, "cdn-media-playlist")
    }

    private fun resolveFromPlaylistBody(
        entryUrl: String,
        fetchFinalUrl: String,
        body: String
    ): ResolvedEntry? {
        if (HlsUrlResolver.isMediaPlaylist(body) && !HlsUrlResolver.isMasterPlaylist(body)) {
            val mediaUrl = if (HlsUrlResolver.isExternalUrl(entryUrl, fetchFinalUrl)) {
                fetchFinalUrl
            } else {
                entryUrl
            }
            return ResolvedEntry(entryUrl, mediaUrl, "direct-media-playlist")
        }

        if (!HlsUrlResolver.isMasterPlaylist(body)) return null

        val variantRef = HlsUrlResolver.selectBestVariant(body)
        val variantUrl = if (variantRef.startsWith("http://", ignoreCase = true) ||
            variantRef.startsWith("https://", ignoreCase = true)
        ) {
            variantRef
        } else {
            HlsUrlResolver.buildReferenceCandidates(
                baseUrls = listOf(fetchFinalUrl, entryUrl),
                reference = variantRef
            ).first()
        }
        return ResolvedEntry(entryUrl, variantUrl, "absolute-variant")
    }

    /**
     * Réplica en Kotlin de lo que devolvía
     * `FfmpegStreamProbe.probeLocalFile(...).mediaPlaylistUrl()` sobre un snapshot local: la
     * última URL `.m3u8` absoluta presente en el cuerpo, prefiriendo la que contiene `_1`
     * (marcador habitual de la primera variante). Sin filtrar por host — igual que ffprobe.
     */
    private fun mediaPlaylistUrlFromBody(body: String): String? {
        val m3u8 = HlsUrlResolver.extractHttpUrls(body)
            .filter { it.contains(".m3u8", ignoreCase = true) }
        return m3u8.lastOrNull { it.contains("_1") } ?: m3u8.lastOrNull()
    }

    /** Fallback existente: solo URLs `.m3u8` de un host DISTINTO al de entrada (CDN externo). */
    private fun findExternalMediaPlaylist(entryUrl: String, body: String): String? {
        val external = HlsUrlResolver.extractHttpUrls(body)
            .filter { it.contains(".m3u8", ignoreCase = true) }
            .filter { HlsUrlResolver.isExternalUrl(entryUrl, it) }
        return external.lastOrNull { it.contains("_1") } ?: external.lastOrNull()
    }
}

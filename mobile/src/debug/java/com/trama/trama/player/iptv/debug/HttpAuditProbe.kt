package com.trama.trama.player.iptv.debug

import androidx.core.net.toUri
import com.trama.trama.core.util.TramaLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * SOLO DEBUG. Sonda HTTP independiente de Media3: hace un `GET` "a mano" contra la URL de stream
 * con las MISMAS cabeceras que arma [com.trama.trama.player.iptv.source.IptvHttpDataSource]
 * (User-Agent + Referer + `Range: bytes=0-`), sigue redirecciones (incl. HTTPS→HTTP), y registra:
 *
 *  - URL final tras redirects, protocolo (h2/http1.1), código y mensaje HTTP;
 *  - `Content-Type`, `Content-Length`, `Content-Range`, `Transfer-Encoding`, `Accept-Ranges`;
 *  - **TTFB** (ms hasta el primer `read()` con datos) y bytes totales leídos en [readWindowMs];
 *  - los primeros 64 bytes en hex (para ver la "basura" de sincronía TS que LibVLC salta).
 *
 * Se ejecuta en un hilo propio; NO toca el pipeline de reproducción. Objetivo: aislar
 * "¿el problema es el servidor/red o es Media3?".
 */
internal object HttpAuditProbe {

    private const val TAG = "IptvHttpAudit"
    private const val readWindowMs = 8_000L
    private const val maxBytes = 512 * 1024

    fun run(url: String, userAgent: String, label: String) {
        Thread({ probe(url, userAgent, label, withRange = true) }, "http-audit-$label").start()
    }

    /** Igual que [run] pero SIN cabecera `Range` — replica lo que envía `OkHttpDataSource` de
     *  Media3 cuando abre en posición 0 (no manda Range). Test decisivo: ¿el servidor necesita Range? */
    fun runNoRange(url: String, userAgent: String, label: String) {
        Thread({ probe(url, userAgent, label, withRange = false) }, "http-audit-$label").start()
    }

    private fun referer(url: String): String? = runCatching {
        val u = url.toUri()
        val scheme = u.scheme ?: return null
        val host = u.host ?: return null
        if (u.port != -1) "$scheme://$host:${u.port}/" else "$scheme://$host/"
    }.getOrNull()

    private fun probe(url: String, userAgent: String, label: String, withRange: Boolean) {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readWindowMs + 2_000, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        val ref = referer(url)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .apply {
                if (withRange) header("Range", "bytes=0-")
                ref?.let { header("Referer", it) }
            }
            .build()

        TramaLog.d(TAG, "[$label] >>> GET range=${if (withRange) "bytes=0-" else "(ninguno)"} ua=\"$userAgent\" referer=${ref ?: "-"} url=$url")
        val t0 = System.nanoTime()
        try {
            client.newCall(req).execute().use { resp ->
                val headersMs = (System.nanoTime() - t0) / 1_000_000
                val h = resp.headers
                TramaLog.d(
                    TAG,
                    "[$label] <<< ${resp.protocol} ${resp.code} ${resp.message}  headersInMs=$headersMs finalUrl=${resp.request.url}"
                )
                TramaLog.d(
                    TAG,
                    "[$label] Content-Type=${h["Content-Type"] ?: "-"} Content-Length=${h["Content-Length"] ?: "-"} " +
                        "Content-Range=${h["Content-Range"] ?: "-"} Transfer-Encoding=${h["Transfer-Encoding"] ?: "-"} " +
                        "Accept-Ranges=${h["Accept-Ranges"] ?: "-"}"
                )
                val redirects = generateSequence(resp.priorResponse) { it.priorResponse }
                    .map { "${it.code}->${it.header("Location") ?: "?"}" }.toList().asReversed()
                if (redirects.isNotEmpty()) TramaLog.d(TAG, "[$label] redirects: ${redirects.joinToString("  ")}")

                val body = resp.body
                if (body == null) {
                    TramaLog.w(TAG, "[$label] body=null")
                    return
                }
                val src = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                var ttfbMs = -1L
                val head = StringBuilder()
                val deadline = System.nanoTime() + readWindowMs * 1_000_000
                while (System.nanoTime() < deadline && total < maxBytes) {
                    val n = src.read(buf)
                    if (n < 0) { TramaLog.d(TAG, "[$label] EOF tras $total bytes"); break }
                    if (n > 0 && ttfbMs < 0) {
                        ttfbMs = (System.nanoTime() - t0) / 1_000_000
                        val take = minOf(n, 64)
                        for (i in 0 until take) head.append("%02x".format(buf[i]))
                        TramaLog.d(TAG, "[$label] TTFB=${ttfbMs}ms  first${take}B=$head")
                    }
                    total += n
                }
                val elapsed = (System.nanoTime() - t0) / 1_000_000
                TramaLog.d(
                    TAG,
                    "[$label] RESUMEN ttfb=${if (ttfbMs < 0) "NUNCA" else "${ttfbMs}ms"} bytes=$total en ${elapsed}ms " +
                        "(${if (elapsed > 0) total * 1000 / elapsed / 1024 else 0} KiB/s)"
                )
            }
        } catch (e: Exception) {
            val elapsed = (System.nanoTime() - t0) / 1_000_000
            TramaLog.e(TAG, "[$label] EXCEPCIÓN tras ${elapsed}ms: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}

package com.trama.trama.player.iptv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.trama.trama.core.util.TramaLog

/**
 * URL final (CDN) ya resuelta del VOD **en reproducción**, para que las reaperturas HTTP del mismo
 * VOD no vuelvan a entrar por la URL original del panel.
 *
 * ## Motivo (logcat 2026-09-20, serie `.mp4` sin faststart)
 * La URL del VOD resuelve por una cadena `reseller → balanceador del panel → … → CDN`. La 1ª apertura
 * funciona (~3 s), pero `Mp4Extractor` lee la cabecera, ve que el `moov` está al final, cierra y
 * reabre con `Range`. Esa reapertura volvía a pedir la URL **original**: el balanceador (que aplica el
 * límite de 1 conexión/cuenta y aún cuenta la conexión recién cerrada) la retenía **15 s y respondía
 * 502**, dos veces seguidas; 43 s sin un fotograma. El CDN final, en cambio, respondía en ~200 ms.
 *
 * ## Ciclo de vida
 * El pin NO vive en el `DataSource` (Media3 crea uno por `MediaPeriod`, y el motor reconstruye el
 * `MediaSource` en sus recuperaciones) sino aquí, a nivel de proceso y con **una sola entrada**: la
 * del VOD actual, indexada por su URL original. Vale para la lectura inicial, el salto al índice, los
 * seeks, la reanudación desde una posición y cualquier `DataSource`/`MediaSource` nuevo de la misma
 * reproducción. [reset] lo borra cuando el motor cambia de medio
 * ([com.trama.trama.player.iptv.IptvPlaybackEngine.setMedia]); un motor nuevo (otra apertura del
 * reproductor) también empieza sin pin, así que la **primera resolución siempre usa la URL original**.
 *
 * Solo VOD. Directo y catch-up siguen con [IptvRedirectPinningDataSource] / sin pin, sin cambios.
 */
internal object IptvVodUrlPin {

    /** Interruptor para medir antes/después sin tocar nada más. `false` = comportamiento anterior. */
    @Volatile var enabled: Boolean = true

    private class Entry(val originalUrl: String, val finalUri: Uri)

    @Volatile private var entry: Entry? = null

    fun get(originalUrl: String): Uri? = entry?.takeIf { it.originalUrl == originalUrl }?.finalUri

    fun set(originalUrl: String, finalUri: Uri) {
        entry = Entry(originalUrl, finalUri)
    }

    fun invalidate(originalUrl: String) {
        if (entry?.originalUrl == originalUrl) entry = null
    }

    fun reset() {
        entry = null
    }
}

/**
 * `DataSource` de VOD que aplica [IptvVodUrlPin]:
 *
 *  1. Sin pin: abre la URL original (OkHttp sigue la cadena de `302`). Si hubo redirección y la
 *     respuesta es de verdad un fichero de vídeo (**por la respuesta**, no por la extensión de la URL:
 *     `Content-Type` de vídeo/binario + longitud conocida), fija la URL final.
 *  2. Con pin: abre directamente la URL final, con el mismo `DataSpec` (posición/`Range`, cabeceras).
 *  3. Si la URL fijada ya no vale (`401/403/404/410`, o responde algo que no es vídeo = token
 *     caducado), descarta el pin y **vuelve a resolver desde la URL original** en esa misma apertura.
 *     No es un reintento añadido: cualquier otro fallo se propaga tal cual a Media3, como antes.
 *
 * Coste cero en la 1ª apertura: no hace ninguna petición extra, solo lee [DataSource.getUri] y las
 * cabeceras de la respuesta que ya se iba a reproducir.
 */
@OptIn(UnstableApi::class)
internal class IptvVodPinningDataSource(
    private val upstream: DataSource,
) : DataSource {

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        if (!IptvVodUrlPin.enabled) return upstream.open(dataSpec)

        val originalUrl = dataSpec.uri.toString()
        val pinned = IptvVodUrlPin.get(originalUrl)
        if (pinned != null) {
            val staleReason = try {
                val length = upstream.open(dataSpec.withUri(pinned))
                val rangeProblem = rangeMismatch(dataSpec)
                if (looksLikeVideoFile(length) && rangeProblem == null) {
                    log("reuse", "pos=${dataSpec.position} host=${pinned.host} len=$length (sin pasar por la URL original)")
                    return length
                }
                rangeProblem ?: "contentType='${contentType()}' len=$length"
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode !in STALE_PIN_RESPONSE_CODES) throw e
                "code=${e.responseCode}"
            }
            runCatching { upstream.close() }
            IptvVodUrlPin.invalidate(originalUrl)
            log("invalidate", "$staleReason host=${pinned.host} -> se resuelve de nuevo desde la URL original")
        }

        val length = upstream.open(dataSpec)
        // Validación de la respuesta ANTES de que el extractor vea un solo byte (2026-10-03). Si una
        // reapertura (salto al índice MKV/moov, seek, reanudación) devuelve una página HTML de error
        // o un rango distinto del pedido, el extractor la parsea como contenedor y revienta con una
        // RuntimeException (p. ej. `IllegalStateException: No valid varint length mask found` del
        // MatroskaExtractor), que Media3 envuelve en `UnexpectedLoaderException` y es FATAL sin
        // reintento. Convertido aquí en IOException, el Loader reintenta por política y, si
        // persiste, IptvPlaybackEngine re-prepara una vez (VOD_SOURCE_ERROR). Vale para cualquier
        // contenedor: no mira qué formato es, solo si la respuesta es la que se pidió.
        rejectIfNotMedia(dataSpec, length)
        val finalUri = upstream.uri
        if (finalUri != null && finalUri != dataSpec.uri && looksLikeVideoFile(length)) {
            IptvVodUrlPin.set(originalUrl, finalUri)
            log("set", "pos=${dataSpec.position} host=${finalUri.host} contentType='${contentType()}' len=$length")
        } else {
            log(
                "skip",
                "pos=${dataSpec.position} redirected=${finalUri != null && finalUri != dataSpec.uri} " +
                    "contentType='${contentType()}' len=$length",
            )
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        upstream.close()
    }

    private fun contentType(): String = upstream.responseHeaders.entries
        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
        ?.value?.firstOrNull()?.lowercase().orEmpty()

    /** Fichero de vídeo con offsets estables: tipo de vídeo/binario y longitud conocida. */
    private fun looksLikeVideoFile(openLength: Long): Boolean {
        if (openLength == C.LENGTH_UNSET.toLong()) return false
        val type = contentType().substringBefore(';').trim()
        return type.startsWith("video/") || type in BINARY_CONTENT_TYPES
    }

    /**
     * `Content-Range` de la respuesta no empieza donde se pidió → descripción del problema; `null`
     * si cuadra, si no se pidió rango o si el servidor contestó `200` sin `Content-Range` (ese caso
     * lo resuelve `OkHttpDataSource` saltando bytes). Solo hay cabeceras en HTTP: ficheros locales
     * (grabaciones) devuelven mapa vacío y nunca se rechazan.
     */
    private fun rangeMismatch(dataSpec: DataSpec): String? {
        if (dataSpec.position <= 0L) return null
        val contentRange = header("Content-Range") ?: return null
        val start = Regex("""bytes\s+(\d+)-""").find(contentRange)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        return if (start != dataSpec.position) "rango pedido=${dataSpec.position} recibido=$contentRange" else null
    }

    /** Respuesta que NO es el medio pedido (HTML/JSON/texto de error, o rango incorrecto): IOException. */
    private fun rejectIfNotMedia(dataSpec: DataSpec, length: Long) {
        val type = contentType().substringBefore(';').trim()
        val textual = type.startsWith("text/") || type in TEXTUAL_CONTENT_TYPES
        // Un `text/plain` con longitud desconocida puede ser un servidor perezoso sirviendo vídeo;
        // solo se rechaza el texto cuando además es una respuesta corta (página de error).
        if (textual && length != C.LENGTH_UNSET.toLong() && length <= MAX_ERROR_PAGE_BYTES) {
            runCatching { upstream.close() }
            log("reject", "pos=${dataSpec.position} contentType='$type' len=$length -> no es el medio (IOException, reintento por política)")
            throw HttpDataSource.InvalidContentTypeException(type, dataSpec)
        }
        val rangeProblem = rangeMismatch(dataSpec)
        if (rangeProblem != null) {
            runCatching { upstream.close() }
            log("reject", "$rangeProblem -> IOException, reintento por política")
            throw HttpDataSource.HttpDataSourceException(
                "Respuesta de rango incorrecta: $rangeProblem",
                dataSpec,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
    }

    private fun header(name: String): String? = upstream.responseHeaders.entries
        .firstOrNull { it.key.equals(name, ignoreCase = true) }
        ?.value?.firstOrNull()

    /** Solo el host: la ruta de las URLs IPTV lleva las credenciales. */
    private fun log(event: String, extra: String) {
        TramaLog.d(TAG, "VOD_PIN $event $extra")
        IptvPerf.mark("vod_pin_$event", extra)
    }

    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            IptvVodPinningDataSource(upstreamFactory.createDataSource())
    }

    private companion object {
        const val TAG = "IptvVodPin"
        val STALE_PIN_RESPONSE_CODES = setOf(401, 403, 404, 410)
        /** Tipos que nunca son un medio progresivo: páginas de error de balanceadores/paneles. */
        val TEXTUAL_CONTENT_TYPES = setOf("application/json", "application/xml", "application/xhtml+xml", "application/javascript")
        /** Una página de error cabe aquí; un vídeo real nunca es tan corto. */
        const val MAX_ERROR_PAGE_BYTES = 256L * 1024L
        val BINARY_CONTENT_TYPES = setOf(
            "application/octet-stream", "binary/octet-stream", "application/mp4", "application/x-matroska",
        )
    }
}

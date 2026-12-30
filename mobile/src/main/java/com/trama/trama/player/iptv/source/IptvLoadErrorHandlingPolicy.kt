package com.trama.trama.player.iptv.source

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.core.ProviderRefusal
import java.net.SocketTimeoutException

/**
 * Política de errores de carga (nivel `Loader`/`DataSource`) del motor Media3 para IPTV.
 *
 * Para **live**, un corte breve de red o un hipo del panel NO debe convertirse de inmediato en un
 * `onPlayerError` fatal: [DefaultLoadErrorHandlingPolicy] solo reintenta 3 veces con un backoff
 * que crece hasta 5 s, y después el reproductor muere. Aquí, para live:
 *
 *  - **read timeout** ([SocketTimeoutException]): el servidor tiene el socket abierto pero dejó de
 *    emitir. Con el `readTimeout` de directo a 5 s ([IptvHttpDataSource]), cada intento ya cuesta
 *    5 s, así que solo [LIVE_TIMEOUT_RETRIES] reintentos antes de escalar (el watchdog de stall
 *    del motor reconstruye en paralelo a los ~5 s de todas formas);
 *  - **5xx / conexión rechazada / reset** (típico del panel al zapear rápido: el panel limita a
 *    1 conexión/cuenta y tarda en liberar la plaza tras cerrar la anterior): en el **primer**
 *    error se cierra el pool OkHttp ([IptvHttpDataSource.evictConnections]) por si quedó un socket
 *    en keep-alive, y el reintento usa un **backoff progresivo** ([liveConnRetryDelay]) para dar
 *    tiempo al panel en vez de martillearlo cada 500 ms;
 *  - **otros IO**: hasta [LIVE_FAST_RETRIES] reintentos a [LIVE_RETRY_DELAY_MS];
 *  - **404 / 410**: definitivo → escalar ya (la URL cambió o el canal está caído).
 *
 * Para **VOD/catch-up** (`isLive == false`) se delega en el comportamiento por defecto de Media3.
 * No cambia decoders, ni LibVLC, ni `:ffmpegmin`.
 */
@OptIn(UnstableApi::class)
class IptvLoadErrorHandlingPolicy(
    private val isLive: Boolean
) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val exception = loadErrorInfo.exception

        // HLS-DETECT: contenedor no reconocido = la URL sirve un playlist HLS (o algo que la ruta
        // progresiva no entiende). NO es transitorio: reintentar 8 veces solo retrasa 4 s el cambio
        // a HlsMediaSource que hace IptvPlaybackEngine. Escalar ya (live y VOD).
        if (exception is UnrecognizedInputFormatException || exception.cause is UnrecognizedInputFormatException) {
            TramaLog.d(TAG, "LOAD_ERROR UnrecognizedInputFormat -> escalar ya (sin reintento de loader)")
            return C.TIME_UNSET
        }

        // HLS-DETECT(inv): el `.m3u8` no devuelve un playlist (`HlsPlaylistParser` -> ParserException
        // sobre el manifest). No es transitorio: reintentar 8 veces solo retrasa ~9 s la
        // reconstrucción como fuente progresiva que hace IptvPlaybackEngine. Escalar ya.
        val parser = exception as? ParserException ?: exception.cause as? ParserException
        if (parser != null && parser.dataType == C.DATA_TYPE_MANIFEST) {
            TramaLog.d(TAG, "LOAD_ERROR ParserException(manifest) -> escalar ya (sin reintento de loader)")
            return C.TIME_UNSET
        }

        val responseCode = (exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        // Rechazo del proveedor (cuenta, sesión, límite): insistir en ráfaga solo lo empeora.
        // PlayerManager inicia sesión y reintenta con espera.
        if (ProviderRefusal.isRefusal(responseCode)) {
            TramaLog.d(TAG, "LOAD_ERROR rechazo del proveedor code=$responseCode -> escalar")
            return C.TIME_UNSET
        }
        if (!isLive) return super.getRetryDelayMsFor(loadErrorInfo)

        if (responseCode == 404 || responseCode == 410) {
            TramaLog.d(TAG, "LOAD_ERROR live responseCode=$responseCode -> escalar (sin reintento de loader)")
            return C.TIME_UNSET
        }

        val isReadTimeout = exception is SocketTimeoutException ||
            exception.cause is SocketTimeoutException
        // 5xx del panel o fallo de conexión (rechazada/reset/timeout de conexión): huele a límite
        // de 1 conexión/cuenta con la plaza aún ocupada por el canal anterior.
        val looksLikeConnLimit = !isReadTimeout && (
            (responseCode != null && responseCode in 500..599) ||
                exception is HttpDataSource.HttpDataSourceException
            )
        if (looksLikeConnLimit && loadErrorInfo.errorCount == 1) {
            IptvHttpDataSource.evictConnections()
        }
        val maxRetries = if (isReadTimeout) LIVE_TIMEOUT_RETRIES else LIVE_FAST_RETRIES

        return if (loadErrorInfo.errorCount <= maxRetries) {
            val delay = if (looksLikeConnLimit) liveConnRetryDelay(loadErrorInfo.errorCount) else LIVE_RETRY_DELAY_MS
            val reason = if (isReadTimeout) "readTimeout" else if (looksLikeConnLimit) "connLimit?" else "io"
            TramaLog.d(
                TAG,
                "LOAD_ERROR live $reason " +
                    "errorCount=${loadErrorInfo.errorCount}/$maxRetries code=$responseCode " +
                    "ex=${exception.javaClass.simpleName} -> reintento loader en ${delay}ms"
            )
            // DIAGNÓSTICO (2026-09-16, "cadena HTTP de zapping"): mismo evento que arriba, pero
            // dentro de la línea de tiempo IPTV_PERF (t+ desde zap_start) para poder ver, en la
            // misma cadena que DNS/TCP/TLS/redirects, CUÁNDO decide reintentar el loader y CUÁNTO
            // hace esperar antes del siguiente intento. No cambia la política: es el mismo `delay`
            // que se devuelve de verdad.
            IptvPerf.mark(
                "loader_retry",
                "reason=$reason errorCount=${loadErrorInfo.errorCount}/$maxRetries code=$responseCode " +
                    "ex=${exception.javaClass.simpleName} delayMs=$delay"
            )
            delay
        } else {
            TramaLog.d(
                TAG,
                "LOAD_ERROR live errorCount=${loadErrorInfo.errorCount} code=$responseCode " +
                    "ex=${exception.javaClass.simpleName} -> escalar a onPlayerError"
            )
            IptvPerf.mark(
                "loader_escalate",
                "errorCount=${loadErrorInfo.errorCount} code=$responseCode ex=${exception.javaClass.simpleName}"
            )
            C.TIME_UNSET
        }
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (isLive) LIVE_FAST_RETRIES + 1 else super.getMinimumLoadableRetryCount(dataType)

    /** Backoff progresivo para el caso "límite de conexión del panel": 800, 1200, 1600, 2000, 2000…
     *  Le da tiempo al panel a liberar la plaza en vez de martillear cada 500 ms (que la mantiene
     *  ocupada). Tope 2 s para no hacer el zapping eterno. */
    private fun liveConnRetryDelay(errorCount: Int): Long =
        (400L + errorCount.coerceAtLeast(1) * 400L).coerceAtMost(2_000L)

    private companion object {
        const val TAG = "IptvLoadError"

        /** Reintentos ante un read-timeout (cada uno cuesta ~5 s -> pocos). */
        const val LIVE_TIMEOUT_RETRIES = 2

        /** Reintentos ante un fallo rápido (conexión rechazada, 5xx): muchos, baratos. */
        const val LIVE_FAST_RETRIES = 8

        /** Retardo fijo entre reintentos: agresivo, recuperación rápida. */
        const val LIVE_RETRY_DELAY_MS = 500L
    }
}

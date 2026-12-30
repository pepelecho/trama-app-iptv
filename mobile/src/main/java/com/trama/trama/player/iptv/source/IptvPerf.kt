package com.trama.trama.player.iptv.source

import android.net.Uri
import androidx.core.net.toUri
import android.os.SystemClock
import com.trama.trama.core.util.TramaLog

/**
 * V-6.x FASE 2A — instrumentación de la cadena real de zapping Media3. **SOLO log, no cambia
 * ningún comportamiento de reproducción.**
 *
 * Cada cambio de canal llama [begin] (fija T0 = zap solicitado); el resto de la cadena
 * ([IptvPlaybackEngine], [UnboundedLengthDataSource], [IptvExtractorsFactory], el
 * [IptvPerfEventListener] de OkHttp) llama a [mark] / los helpers `*Once`. Se emite una línea
 * parseable por evento:
 *
 * ```
 * IPTV_PERF <event> ch=<host/último-segmento> gen=<n> t+<ms desde zap>ms [k=v ...]
 * ```
 *
 * Nunca se registran credenciales: `ch=` es `host + "/" + último segmento de path` (las
 * credenciales Xtream van en segmentos intermedios de la ruta).
 *
 * Puntos MEDIDOS directamente: `zap_start`, `stop`, `evict`, `defer_start`, `prepare`,
 * `datasource_open`, `datasource_open_done`, `first_byte`, `decoder_init`, `first_frame`,
 * `ready`, y del EventListener `http_dns_*`, `http_tcp_*`, `http_tls_*`, `http_conn_acquired`,
 * `http_req_sent`, `http_ttfb`, `http_headers`.
 * Puntos APROXIMADOS: `first_sample` (= `onVideoInputFormatChanged`, el extractor ya entregó el
 * `Format` de vídeo — ligeramente posterior al primer paquete TS parseado);
 * `first_position_advance` (muestreado cada 500 ms por el ticker HDR, ±500 ms).
 *
 * DIAGNÓSTICO (2026-09-16, "cadena HTTP de zapping" — por qué Media3 varía tanto entre zap_start y
 * first_byte, y por qué a veces hay 502/redirects/reintentos): eventos añadidos, todos vía
 * [IptvHttpDataSource.responseLogger] (network interceptor, se ejecuta una vez por cada petición
 * de verdad enviada, incluyendo cada salto de redirect y cada reintento interno de OkHttp) o vía
 * [IptvLoadErrorHandlingPolicy] (reintentos del `Loader` de Media3, una capa por encima de OkHttp):
 *  - `http_redirect` — un salto 3xx con `Location`: `from=`/`to=` (URLs anonimizadas) + `tookMs=`
 *    de ESE salto concreto (tiempo de ESE servidor en responder el redirect, no el total).
 *  - `http_effective_connection` — la respuesta 2xx que de verdad empieza a servir datos (la
 *    última del posible encadenado de redirects): `url=` es la conexión efectiva.
 *  - `http_error_response` — respuesta con código de error (p.ej. 502) que NO es un redirect.
 *  - `http_request_failed` — la petición ni siquiera obtuvo respuesta (IOException: conexión
 *    rechazada/reset/timeout) antes de que OkHttp reintentara o de que la `Call` fallara del todo.
 *  - `loader_retry` / `loader_escalate` — decisión de [IptvLoadErrorHandlingPolicy] (una capa por
 *    ENCIMA de OkHttp: se dispara cuando el `Loader` de Media3 considera fallido el intento
 *    completo, no una `Call` de OkHttp individual): `reason=`/`code=`/`ex=` explican el motivo,
 *    `delayMs=` es la espera real antes del siguiente intento (mismo valor que se devuelve a
 *    Media3, no una aproximación).
 *
 * Todos comparten el mismo `call=` (con los `http_*` del EventListener) para poder reconstruir la
 * cadena completa de una `Call` lógica: DNS/TCP/TLS del primer salto -> `http_redirect` (si lo hay,
 * puede haber varios) -> nueva DNS/TCP/TLS si el redirect cambia de host -> `http_effective_connection`
 * -> `first_byte`. La ausencia de `http_dns_start`/`http_tcp_start` antes de un `http_redirect` o de
 * `http_effective_connection` indica reutilización de conexión del pool (keep-alive), no una conexión
 * nueva — así se distingue "nueva conexión" (dns+tcp+tls antes de recibir datos) de "conexión
 * reutilizada" (solo ttfb/headers) sin necesitar ningún cambio de stack: el `EventListener` de OkHttp
 * YA expone DNS/TCP/TLS por separado (ver [IptvPerfEventListener]) — no hacía falta sustituirlo ni
 * añadir un stack HTTP distinto para conseguir este desglose.
 */
internal object IptvPerf {

    private const val TAG = "IptvPerf"

    @Volatile private var t0Ms: Long = 0L
    @Volatile private var label: String = "-"
    @Volatile private var generation: Int = 0
    @Volatile private var firstByteDone = false
    @Volatile private var firstSampleDone = false
    @Volatile private var firstPositionDone = false

    /** Nuevo zap: fija T0 y resetea los flags "una sola vez". */
    fun begin(streamUrl: String) {
        t0Ms = SystemClock.elapsedRealtime()
        label = safeLabel(streamUrl)
        generation++
        firstByteDone = false
        firstSampleDone = false
        firstPositionDone = false
        emit("zap_start", "")
    }

    fun mark(event: String, extra: String = "") {
        if (t0Ms == 0L) return
        emit(event, extra)
    }

    /** Primer `read()` del `DataSource` que devuelve bytes (T8). */
    fun markFirstByteOnce(bytesRead: Int) {
        if (firstByteDone || bytesRead <= 0 || t0Ms == 0L) return
        firstByteDone = true
        emit("first_byte", "bytes=$bytesRead")
    }

    /** Extractor entregó el `Format` de vídeo (T9, aprox). */
    fun markFirstSampleOnce(extra: String) {
        if (firstSampleDone || t0Ms == 0L) return
        firstSampleDone = true
        emit("first_sample", extra)
    }

    /** `currentPosition` avanzó por primera vez (T13, aprox — muestreo 500 ms). */
    fun markFirstPositionOnce(positionMs: Long) {
        if (firstPositionDone || positionMs <= 0L || t0Ms == 0L) return
        firstPositionDone = true
        emit("first_position_advance", "pos=${positionMs}ms")
    }

    /** Para el EventListener de OkHttp: puede haber varias `Call` en vuelo (teardown del canal
     *  anterior + nueva); se etiqueta con `call=` para desambiguar al parsear. */
    fun http(event: String, callId: String, host: String?, extra: String = "") {
        if (t0Ms == 0L) return
        emit(event, "call=$callId host=${host ?: "-"}${if (extra.isBlank()) "" else " $extra"}")
    }

    /** V-6.x FASE 2D — línea `IPTV_CONN <event> ...` para el ciclo de vida de la conexión LIVE
     *  del canal anterior al cambiar de canal. */
    fun conn(event: String, extra: String = "") {
        if (t0Ms == 0L) {
            TramaLog.d("IptvConn", "IPTV_CONN $event (pre-zap)${if (extra.isBlank()) "" else " $extra"}")
            return
        }
        TramaLog.d(
            "IptvConn",
            "IPTV_CONN $event ch=$label gen=$generation t+${SystemClock.elapsedRealtime() - t0Ms}ms" +
                (if (extra.isBlank()) "" else " $extra")
        )
    }

    private fun emit(event: String, extra: String) {
        TramaLog.d(
            TAG,
            "IPTV_PERF $event ch=$label gen=$generation t+${SystemClock.elapsedRealtime() - t0Ms}ms" +
                (if (extra.isBlank()) "" else " $extra")
        )
    }

    private fun safeLabel(url: String): String = runCatching {
        val uri = url.toUri()
        val host = uri.host ?: "-"
        val last = uri.lastPathSegment.orEmpty()
        if (last.isEmpty()) host else "$host/$last"
    }.getOrDefault("-")
}

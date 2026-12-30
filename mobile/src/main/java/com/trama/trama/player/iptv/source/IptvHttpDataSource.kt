package com.trama.trama.player.iptv.source

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.trama.trama.core.net.NetTrace
import com.trama.trama.core.util.PlaylistUserAgent
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.utils.StreamAnalyzer
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Fábrica de `DataSource` HTTP(S) del motor Media3 (`player/iptv`), sobre OkHttp.
 *
 * Dos clientes que **comparten pool de conexiones y dispatcher**:
 *  - [liveClient]: `readTimeout` corto ([LIVE_READ_TIMEOUT_S] s). Un canal de directo que deja de
 *    enviar datos ese tiempo está muerto — cuanto antes falle el `read`, antes reconecta
 *    ([IptvLoadErrorHandlingPolicy] + watchdog). Objetivo: recuperación rápida (~2 s).
 *  - [vodClient]: `readTimeout` largo (30 s) para VOD y catch-up (el servidor de `timeshift.php`
 *    puede tardar en preparar el primer byte y NO queremos cortar una reproducción buena).
 *
 * [evictConnections] cierra de verdad todos los sockets del pool: se usa al pasar de directo a
 * catch-up en el mismo panel, porque el panel IPTV limita a **1 conexión/cuenta** y la conexión
 * de directo recién cerrada (keep-alive) puede seguir contando hasta que el socket muere.
 *
 * ## V-6.x FASE 2D — liberación determinista de la conexión LIVE anterior
 * El [liveClient] lleva un [Interceptor] que guarda la [Call] de directo en curso ([activeLiveCall]).
 * [cancelActiveLiveRequest] permite cancelarla explícitamente al cambiar de canal (solo LIVE; VOD
 * y catch-up van por [vodClient] y no se ven afectados). El corte real solo ocurre si
 * [experimentCancelActiveLive] está activo (A/B). El resto del tiempo es SOLO instrumentación
 * (`IPTV_CONN`) para demostrar si Media3 ya cierra la `Call` a tiempo por su cuenta.
 *
 * Independiente de LibVLC y de `:ffmpegmin`. No toca decoders.
 */
@OptIn(UnstableApi::class)
object IptvHttpDataSource {

    /**
     * User-Agent por defecto cuando la lista no define uno. UA propia del motor Media3
     * ([PlaylistUserAgent.MEDIA3_FALLBACK] = `Trama/<versión> (Android; Media3)`, versión de `BuildConfig`): identifica la app y el motor, y es
     * una UA aceptada por los paneles, distinta de la de LibVLC (`VLC/3.0.21 LibVLC/3.0.21`). Antes
     * Media3 mandaba `"Trama/1.0 (Media3)"`, una UA desconocida que los paneles pueden capar.
     */
    val DEFAULT_USER_AGENT: String get() = PlaylistUserAgent.MEDIA3_FALLBACK

    /** `readTimeout` para directo: un stream vivo trocea datos de forma constante; 5 s sin un
     *  solo byte = caído. Reconectar en ~2 s exige justamente no esperar más. */
    private const val LIVE_READ_TIMEOUT_S = 5L

    private val connectionPool = ConnectionPool()
    private val dispatcher = Dispatcher()

    // --- V-6.x FASE 2D ---
    /** `Call` de directo en curso (última abierta por [liveClient]). */
    @Volatile private var activeLiveCall: Call? = null
    /** A/B: si `true`, [cancelActiveLiveRequest] llama de verdad a `Call.cancel()`. `false` = solo log.
     *  V-6.x FASE 2D — A/B concluido: Media3 ya cierra la Call anterior ~40 ms ANTES de abrir la
     *  nueva (`active_response_close` precede a `active_request_open` en cada zap limpio), así que el
     *  corte explícito no aporta. Queda en `false` (solo instrumentación `IPTV_CONN`). */
    @Volatile var experimentCancelActiveLive: Boolean = false

    /** Interceptor SOLO del [liveClient]: registra la `Call` de directo en curso. */
    private val liveCallTracker = Interceptor { chain ->
        val call = chain.call()
        activeLiveCall = call
        IptvPerf.conn("active_request_open", "call=${callId(call)}")
        val response: Response = chain.proceed(chain.request())
        response
    }

    private fun callId(call: Call): String = Integer.toHexString(System.identityHashCode(call))

    /** Oculta credenciales Xtream (van en segmentos de la ruta, no en query string — ver
     *  [com.trama.trama.player.iptv.IptvPlaybackEngine.anonymizeUrl], misma idea). */
    private fun anonymizeUrl(url: okhttp3.HttpUrl): String = runCatching {
        val segs = url.pathSegments.filter { it.isNotEmpty() }
        val shown = when {
            segs.size >= 2 -> "${segs.first()}/…/${segs.last()}"
            segs.size == 1 -> segs.first()
            else -> ""
        }
        "${url.scheme}://${url.host}/$shown"
    }.getOrDefault("***")

    /** Igual que [anonymizeUrl] pero para un `Location` de redirect, que puede ser relativo —
     *  se resuelve contra la URL de origen antes de anonimizar. */
    private fun anonymizeLocation(from: okhttp3.HttpUrl, location: String): String =
        runCatching { from.resolve(location)?.let(::anonymizeUrl) }.getOrNull() ?: "***"

    /**
     * Log detallado de la respuesta REAL del servidor en CADA intento (incluye reintentos
     * internos de OkHttp por fallo de conexión/ruta, no solo el intento inicial) — se añade como
     * `addNetworkInterceptor` en vez de `addInterceptor` para que se ejecute una vez por petición
     * de verdad enviada a la red, y no una sola vez por `Call` lógica cuando OkHttp reintenta por
     * su cuenta. Pensado para acotar el "hasta 30s en cargar" en frío (reinicio/reinstalación):
     * status, headers y (solo si la respuesta NO es 2xx) un fragmento del cuerpo del error del
     * panel, vía `peekBody` (no consume el cuerpo real que luego lee el reproductor).
     *
     * DIAGNÓSTICO (2026-09-16, "cadena HTTP de zapping"): al ser `addNetworkInterceptor`, esta
     * función se ejecuta una vez por CADA petición de verdad enviada a la red — eso incluye cada
     * salto de un redirect 3xx seguido automáticamente por OkHttp (`followRedirects`) y cada
     * reintento interno de conexión (`retryOnConnectionFailure`), no solo la petición inicial de la
     * `Call` lógica. Por eso es el punto correcto para desglosar la cadena completa: aquí se añaden
     * los eventos `IPTV_PERF http_redirect` / `http_effective_connection` / `http_error_response` /
     * `http_request_failed` (vía [IptvPerf.http], mismo `call=` que el resto de la cadena de
     * [IptvPerfEventListener] — mismo `Integer.toHexString(identityHashCode(call))` en ambos sitios,
     * así que un `call=` dado correlaciona DNS/TCP/TLS con estos eventos). **No cambia ninguna
     * política**: sigue siendo el mismo `followRedirects`/`retryOnConnectionFailure` de siempre, solo
     * se observa lo que OkHttp ya hacía.
     */
    private fun responseLogger(isLive: Boolean) = Interceptor { chain ->
        val request = chain.request()
        val callId = callId(chain.call())
        val label = if (isLive) "LIVE" else "VOD"
        val startNs = System.nanoTime()
        val response = try {
            chain.proceed(request)
        } catch (e: java.io.IOException) {
            val tookMs = (System.nanoTime() - startNs) / 1_000_000
            TramaLog.w(
                "IptvHttpResponse",
                "[$label] call=$callId url=${anonymizeUrl(request.url)} " +
                    "FALLÓ tras ${tookMs}ms: ${e.javaClass.simpleName}: ${e.message}"
            )
            IptvPerf.http(
                "http_request_failed", callId, request.url.host,
                "url=${anonymizeUrl(request.url)} tookMs=$tookMs err=${e.javaClass.simpleName}: ${e.message}"
            )
            throw e
        }
        val tookMs = (System.nanoTime() - startNs) / 1_000_000
        val headers = response.headers.joinToString("; ") { (name, value) -> "$name=$value" }
        val bodyPreview = if (!response.isSuccessful) {
            runCatching { response.peekBody(2_048).string() }.getOrDefault("").take(500)
        } else {
            ""
        }
        TramaLog.d(
            "IptvHttpResponse",
            "[$label] call=$callId url=${anonymizeUrl(request.url)} " +
                "status=${response.code} ${response.message} protocol=${response.protocol} tookMs=$tookMs " +
                "headers=[$headers]" + (if (bodyPreview.isNotBlank()) " body=\"$bodyPreview\"" else "")
        )

        val location = response.header("Location")
        when {
            response.code in 300..399 && location != null -> IptvPerf.http(
                "http_redirect", callId, request.url.host,
                "from=${anonymizeUrl(request.url)} to=${anonymizeLocation(request.url, location)} " +
                    "status=${response.code} tookMs=$tookMs"
            )
            response.isSuccessful -> IptvPerf.http(
                "http_effective_connection", callId, request.url.host,
                "url=${anonymizeUrl(request.url)} status=${response.code} protocol=${response.protocol} tookMs=$tookMs"
            )
            else -> IptvPerf.http(
                "http_error_response", callId, request.url.host,
                "url=${anonymizeUrl(request.url)} status=${response.code} tookMs=$tookMs"
            )
        }
        response
    }

    /** Lo llama el [IptvPerfEventListener] del [liveClient] al terminar/fallar una `Call`. */
    internal fun onLiveCallFinished(call: Call, failed: Boolean) {
        if (activeLiveCall === call) {
            IptvPerf.conn("active_response_close", "call=${callId(call)} failed=$failed")
            activeLiveCall = null
        }
    }

    /**
     * V-6.x FASE 2D — al cambiar de canal (SOLO live->live), antes de `evictConnections()`.
     * Siempre registra el estado de la `Call` anterior (`IPTV_CONN active_at_zap`). Solo la cancela
     * de verdad si [experimentCancelActiveLive]. Devuelve `true` si había una `Call` viva.
     */
    fun cancelActiveLiveRequest(reason: String): Boolean {
        val call = activeLiveCall
        if (call == null) {
            IptvPerf.conn("active_at_zap", "present=false")
            return false
        }
        val canceled = call.isCanceled()
        IptvPerf.conn("active_at_zap", "present=true canceled=$canceled executed=${call.isExecuted()} call=${callId(call)}")
        if (experimentCancelActiveLive && !canceled) {
            runCatching { call.cancel() }
            IptvPerf.conn("active_request_cancel", "reason=$reason call=${callId(call)}")
        }
        return true
    }

    private fun baseBuilder(isLive: Boolean): OkHttpClient.Builder {
        val b = OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            // AJUSTE (2026-09-16, "primera conexión lenta/variable"): 15s -> 8s. La instrumentación
            // de red (ver IptvPerfEventListener) mostró tramos de varios segundos SOLO en el TCP
            // connect, compatibles con OkHttp probando varias IPs de una misma resolución DNS una
            // detrás de otra (RouteSelector) cuando la primera está filtrada/no responde -- con 15s
            // de margen, un único intento fallido puede comerse la mayor parte de esa espera antes
            // de pasar a la siguiente IP. Bajarlo a 8s no cambia CUÁNTAS IPs prueba ni el orden, solo
            // acorta cuánto puede tardar UN intento fallido en particular antes de que OkHttp pase al
            // siguiente. No toca redirects/retries/UA/buffers.
            .connectTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            // AJUSTE (2026-09-16, "primera conexión lenta/variable"): cuando el host resuelve a
            // varias IPs, prueba primero las que [IptvAddressHealth] sabe que funcionaron la última
            // vez y deja para el final las que fallaron hace poco -- ver KDoc de
            // [IptvHealthAwareDns]. No cambia CUÁNTAS IPs prueba ni descarta ninguna, solo el orden.
            .dns(IptvHealthAwareDns())
            // V-6.x FASE 2A: desglose DNS/TCP/TLS/TTFB de la apertura HTTP (solo log, no cambia red).
            .eventListenerFactory { IptvPerfEventListener(isLive = isLive) }
            .addNetworkInterceptor(responseLogger(isLive))
            // DEPURACIÓN: traza de servidores consultados bajo la etiqueta `Trama:Net` (solo observa).
            .addNetworkInterceptor(NetTrace.Interceptor(if (isLive) "stream-directo" else "stream-vod"))
        if (isLive) b.addInterceptor(liveCallTracker)
        return b
    }

    private val vodClient: OkHttpClient by lazy {
        baseBuilder(isLive = false).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private val liveClient: OkHttpClient by lazy {
        baseBuilder(isLive = true).readTimeout(LIVE_READ_TIMEOUT_S, TimeUnit.SECONDS).build()
    }

    /**
     * Fuerza la construcción (perezosa hasta ahora) de ambos [OkHttpClient] fuera del camino
     * crítico de la primera reproducción de la sesión -- ver [com.trama.trama.player.iptv.IptvPlaybackEngine.warmup].
     * `OkHttpClient.Builder().build()` es donde OkHttp resuelve `Platform.get()` (detección de la
     * plataforma TLS del proceso, reflexión sobre Conscrypt/BoringSSL) la primera vez que se toca
     * en todo el proceso -- ese coste, antes se pagaba dentro del primer `factory()` real, justo
     * cuando el usuario ya estaba esperando a que el canal arrancara. No abre ninguna conexión de
     * red: construir un `OkHttpClient` no contacta ningún servidor por sí solo.
     */
    fun warmUp() {
        vodClient
        liveClient
    }

    fun factory(context: Context, userAgent: String?, isLive: Boolean, url: String): DataSource.Factory {
        // Paridad con LibVLC ([VlcEngine]): además de la UA, los paneles/CDN IPTV con anti-leech
        // (ej. redirección reseller -> CDN) exigen el `Referer` del host de origen para servir el
        // cuerpo; sin él aceptan la conexión y NO envían datos (BUFFERING infinito). LibVLC manda
        // `--http-referrer=<scheme>://<host>/` — se replica aquí. `Accept-Encoding: identity` evita
        // que OkHttp pida gzip transparente sobre un MPEG-TS.
        val defaultHeaders = buildMap {
            StreamAnalyzer.refererForUrl(url)?.let { put("Referer", it) }
            put("Accept-Encoding", "identity")
        }
        // UA de la lista si la hay; si no, el fallback propio de Media3 (Lavf/FFmpeg).
        val resolvedUa = PlaylistUserAgent.forMedia3(userAgent)
        TramaLog.d(
            "IptvHttpDataSource",
            "factory live=$isLive ua=$resolvedUa referer=${defaultHeaders["Referer"] ?: "-"}"
        )
        val http = OkHttpDataSource.Factory(if (isLive) liveClient else vodClient)
            .setUserAgent(resolvedUa)
            .setDefaultRequestProperties(defaultHeaders)
        // DefaultDataSource añade soporte para esquemas locales (file/asset/...) además de HTTP;
        // para IPTV solo se usa la rama HTTP, pero es el patrón estándar de Media3.
        return DefaultDataSource.Factory(context.applicationContext, http)
    }

    /**
     * Cierra todos los sockets del pool (directo + catch-up comparten pool). Se llama al cambiar
     * de directo a catch-up, o al reconectar el mismo directo, para que el panel (1 conexión/cuenta)
     * libere la plaza YA. `evictAll()` hace I/O de red (close-notify TLS) -> **nunca en el hilo
     * principal**: se ejecuta en el executor de OkHttp, fire-and-forget.
     */
    /**
     * Fin de una reproducción (`stop`/`hardStop`/`release` del motor): que no quede NINGÚN socket del
     * reproductor abierto contra el panel. Medido 2026-09-20 con `ss` en el Streamer: tras
     * `ExoPlayer.release()` el pool conservaba en keep-alive (5 min por defecto) los sockets de cada
     * salto de la cadena de redirecciones -- reseller, **balanceador del panel**, nodo intermedio,
     * CDN -- con la app ya en segundo plano y otro reproductor usando la misma cuenta.
     *
     * `evictAll()` solo cierra conexiones **ociosas**; la del stream en curso la cierra el propio
     * OkHttp al cancelarse su `Call` (cuerpo sin terminar = socket no reutilizable). Ese cierre lo
     * hace el hilo del `Loader` de forma asíncrona, así que una `Call` que acabe limpia justo después
     * devolvería su socket al pool: por eso hay una segunda pasada diferida. No retrasa nada (corre
     * aparte, después de soltar el reproductor) y no puede cortar una reproducción nueva, porque una
     * conexión en uso nunca está ociosa.
     */
    fun evictConnectionsAfterPlayback() {
        evictConnections()
        mainHandler.postDelayed({ evictConnections() }, POST_PLAYBACK_EVICT_DELAY_MS)
    }

    private const val POST_PLAYBACK_EVICT_DELAY_MS = 1_500L
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun evictConnections() {
        dispatcher.executorService.execute {
            runCatching {
                val before = connectionPool.connectionCount()
                connectionPool.evictAll()
                TramaLog.d("IptvHttpDataSource", "evictConnections: pool cerrado ($before conexiones)")
            }.onFailure { TramaLog.w("IptvHttpDataSource", "evictConnections falló: ${it.message}") }
        }
    }
}

package com.trama.trama.core.net

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.trama.trama.core.net.splitvpn.DestinationRecorder
import com.trama.trama.core.util.TramaLog
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress

/**
 * DEPURACIÓN — traza de red de la apertura de un canal bajo UNA sola etiqueta de Logcat:
 * **`Trama:Net`** (filtro en Android Studio: `tag:Trama:Net`).
 *
 * **Solo observa.** No abre conexiones, no reintenta, no lee cuerpos y no toca la política de
 * redirecciones: [Interceptor] llama a `proceed()` una única vez y devuelve la respuesta tal cual.
 * Se engancha como *network interceptor*, así que ve cada salto real (reseller → balanceador → CDN).
 *
 * Al abrir un canal ([beginChannel]) se abre una sección; cada petición/DNS se escribe al momento
 * con `+ms` desde la apertura, y a los [SUMMARY_DELAY_MS] (o al abrir el siguiente canal) se
 * vuelca el resumen de servidores consultados con sus IPs y CDN detectado (Cloudflare por
 * cabeceras `Server`/`CF-RAY` o por rango de IP).
 *
 * Credenciales: las URLs se anonimizan (`host/primer/…/último`, y en query string solo se muestra
 * `action`), igual criterio que `IptvHttpDataSource.anonymizeUrl`.
 *
 * Interruptor: [ENABLED] = [TramaLog.ENABLED] (debug sí; release según `tramaLogs`). Para retirarlo
 * del todo basta con revertir el commit que lo introdujo.
 */
object NetTrace {

    val ENABLED: Boolean get() = TramaLog.ENABLED

    private const val TAG = "Net"
    private const val SUMMARY_DELAY_MS = 15_000L
    /** Una segunda llamada a [beginChannel] con la misma URL dentro de esta ventana no abre sección
     *  nueva (p. ej. el prefetch de DNS del reproductor y luego el `setMedia` del motor). */
    private const val SAME_CHANNEL_WINDOW_MS = 10_000L

    private class HostInfo {
        val sources = LinkedHashSet<String>()
        val ips = LinkedHashSet<String>()
        val statuses = ArrayList<String>()
        var cdn: String? = null
        var requests = 0
    }

    private val lock = Any()
    private var t0Ms = 0L
    private var generation = 0
    private var currentUrl: String? = null
    private var label = "-"
    private var summaryDone = true
    private val hosts = LinkedHashMap<String, HostInfo>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    // ---------------------------------------------------------------- sección por canal

    fun beginChannel(engine: String, title: String?, url: String) {
        if (!ENABLED) return
        val gen: Int
        synchronized(lock) {
            val now = SystemClock.elapsedRealtime()
            if (url == currentUrl && now - t0Ms < SAME_CHANNEL_WINDOW_MS) {
                emit("    motor=$engine${title?.let { " \"$it\"" } ?: ""}")
                return
            }
            if (!summaryDone) summaryLocked("canal siguiente")
            t0Ms = now
            generation++
            currentUrl = url
            label = anonymize(url)
            hosts.clear()
            summaryDone = false
            gen = generation
            emit("══════ ABRIR CANAL #$gen [$engine]${title?.let { " \"$it\"" } ?: ""} → $label ══════")
        }
        handler.postDelayed({
            synchronized(lock) {
                if (generation == gen && !summaryDone) summaryLocked("${SUMMARY_DELAY_MS / 1000}s")
            }
        }, SUMMARY_DELAY_MS)
    }

    // ---------------------------------------------------------------- eventos

    fun dns(source: String, host: String, addresses: List<InetAddress>, tookMs: Long? = null) {
        // Registro de destinos para el split VPN (independiente del interruptor de logs).
        if (DestinationRecorder.enabled) {
            runCatching { DestinationRecorder.onDns(source, host, addresses.mapNotNull { it.hostAddress }) }
        }
        if (!ENABLED) return
        val ips = addresses.mapNotNull { it.hostAddress }
        val cdn = addresses.firstNotNullOfOrNull { cdnByIp(it) }
        synchronized(lock) {
            val info = hosts.getOrPut(host) { HostInfo() }
            info.sources += source
            info.ips += ips
            if (cdn != null) info.cdn = info.cdn ?: cdn
            emit(
                "${rel()} [$source] DNS $host → ${ips.joinToString(", ")}" +
                    (tookMs?.let { " (${it}ms)" } ?: "") + (cdn?.let { " · $it" } ?: "")
            )
        }
    }

    fun dnsFailed(source: String, host: String, error: Throwable) {
        if (!ENABLED) return
        synchronized(lock) {
            hosts.getOrPut(host) { HostInfo() }.sources += source
            emit("${rel()} [$source] DNS $host FALLÓ: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    /** Intento TCP a UNA IP concreta que falló (OkHttp pasa a la siguiente IP del DNS). */
    fun tcpFailed(source: String, host: String, ip: String, error: Throwable) {
        if (!ENABLED) return
        synchronized(lock) {
            val info = hosts.getOrPut(host) { HostInfo() }
            info.sources += source
            info.ips += ip
            info.statuses += "TCP-ERR($ip)"
            emit("${rel()} [$source] TCP $host ip=$ip FALLÓ: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    /** Petición hecha por un componente que no pasa por OkHttp (LibVLC, HttpsURLConnection,
     *  Glide…): solo se sabe la URL, no el detalle del intercambio. */
    fun note(source: String, url: String, detail: String = "") {
        if (DestinationRecorder.enabled) {
            runCatching { DestinationRecorder.onRequest(source, url) }
        }
        if (!ENABLED) return
        val host = url.toHttpUrlOrNull()?.host ?: runCatching { java.net.URI(url).host }.getOrNull() ?: "-"
        synchronized(lock) {
            val info = hosts.getOrPut(host) { HostInfo() }
            info.sources += source
            info.requests++
            emit("${rel()} [$source] ${anonymize(url)}${if (detail.isBlank()) "" else " · $detail"}")
        }
    }

    private fun onResponse(
        source: String,
        method: String,
        url: HttpUrl,
        ip: String?,
        response: Response,
        tookMs: Long
    ) {
        val server = response.header("Server")
        val cfRay = response.header("CF-RAY")
        val via = response.header("Via")
        val xCache = response.header("X-Cache")
        val location = response.header("Location")
        val cdn = when {
            cfRay != null || server.equals("cloudflare", ignoreCase = true) -> "Cloudflare"
            else -> ip?.let { runCatching { cdnByIp(InetAddress.getByName(it)) }.getOrNull() }
        }
        synchronized(lock) {
            val info = hosts.getOrPut(url.host) { HostInfo() }
            info.sources += source
            if (ip != null) info.ips += ip
            info.requests++
            info.statuses += response.code.toString()
            if (cdn != null) info.cdn = info.cdn ?: cdn
            val sb = StringBuilder()
            sb.append(rel()).append(" [").append(source).append("] ")
                .append(method).append(' ').append(anonymize(url))
                .append(" → ").append(response.code)
                .append(" (").append(tookMs).append("ms, ").append(response.protocol).append(')')
            if (ip != null) sb.append(" ip=").append(ip)
            if (cdn != null) sb.append(" cdn=").append(cdn)
            if (server != null) sb.append(" server=").append(server)
            if (cfRay != null) sb.append(" cf-ray=").append(cfRay)
            if (via != null) sb.append(" via=").append(via)
            if (xCache != null) sb.append(" x-cache=").append(xCache)
            if (location != null && response.code in 300..399) {
                val to = runCatching { url.resolve(location)?.let(::anonymize) }.getOrNull() ?: "***"
                sb.append(" ⇒ REDIRECCIÓN a ").append(to)
            }
            emit(sb.toString())
        }
    }

    private fun onFailed(source: String, method: String, url: HttpUrl, ip: String?, e: IOException, tookMs: Long) {
        synchronized(lock) {
            val info = hosts.getOrPut(url.host) { HostInfo() }
            info.sources += source
            if (ip != null) info.ips += ip
            info.requests++
            info.statuses += "ERR"
            emit(
                "${rel()} [$source] $method ${anonymize(url)} → FALLÓ tras ${tookMs}ms" +
                    (ip?.let { " ip=$it" } ?: "") + " ${e.javaClass.simpleName}: ${e.message}"
            )
        }
    }

    // ---------------------------------------------------------------- interceptor OkHttp

    /**
     * Añadir SIEMPRE con `addNetworkInterceptor` (un registro por salto real de red). Observador
     * puro: un único `proceed()`, sin leer ni envolver el cuerpo.
     */
    class Interceptor(private val source: String) : okhttp3.Interceptor {
        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request = chain.request()
            val record = DestinationRecorder.enabled
            if (!ENABLED && !record) return chain.proceed(request)
            // IP del socket REAL de este salto (no la del DNS): solo existe en un network interceptor.
            val ip = chain.connection()?.route()?.socketAddress?.address?.hostAddress
            val startNs = System.nanoTime()
            val response = try {
                chain.proceed(request)
            } catch (e: IOException) {
                if (ENABLED) runCatching { onFailed(source, request.method, request.url, ip, e, elapsed(startNs)) }
                if (record) runCatching { recordHop(chain.call(), request.url, ip, null, null) }
                throw e
            }
            if (ENABLED) runCatching { onResponse(source, request.method, request.url, ip, response, elapsed(startNs)) }
            if (record) runCatching { recordHop(chain.call(), request.url, ip, response.code, response.header("Location")) }
            return response
        }

        private fun elapsed(startNs: Long) = (System.nanoTime() - startNs) / 1_000_000

        /**
         * Encadena los saltos de una misma `Call` (cada redirección pasa por aquí una vez) para
         * poder registrar `redirect_chain`. Solo se guardan HOSTS, nunca rutas ni query.
         */
        private fun recordHop(call: okhttp3.Call, url: HttpUrl, ip: String?, status: Int?, location: String?) {
            val previous = synchronized(hopChains) { hopChains.getOrPut(call) { ArrayList() }.toList() }
            val locationHost = location?.let { runCatching { url.resolve(it)?.host }.getOrNull() }
            DestinationRecorder.onHttpHop(source, url.host, ip, status, locationHost, previous)
            synchronized(hopChains) {
                if (status != null && status in 300..399) hopChains[call]?.add(url.host)
                else hopChains.remove(call)
            }
        }
    }

    private val hopChains = java.util.WeakHashMap<okhttp3.Call, MutableList<String>>()

    // ---------------------------------------------------------------- resumen

    private fun summaryLocked(reason: String) {
        summaryDone = true
        if (generation == 0) return
        emit("────── RESUMEN CANAL #$generation ($reason) → $label · ${hosts.size} servidores ──────")
        hosts.entries.forEachIndexed { i, (host, info) ->
            emit(
                "  ${i + 1}. $host" +
                    (info.cdn?.let { " [$it]" } ?: "") +
                    " ips=${info.ips.joinToString(",").ifEmpty { "-" }}" +
                    " peticiones=${info.requests}" +
                    (if (info.statuses.isEmpty()) "" else " estados=${info.statuses.joinToString(",")}") +
                    " origen=${info.sources.joinToString(",")}"
            )
        }
        emit("──────────────────────────────────────────────")
    }

    // ---------------------------------------------------------------- utilidades

    private fun rel(): String =
        if (t0Ms == 0L) "+?ms" else "+${SystemClock.elapsedRealtime() - t0Ms}ms"

    private fun emit(line: String) = TramaLog.d(TAG, line)

    fun anonymize(url: String): String =
        url.toHttpUrlOrNull()?.let(::anonymize)
            ?: runCatching {
                val uri = java.net.URI(url)
                val segs = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
                "${uri.scheme}://${uri.host}${if (uri.port > 0) ":${uri.port}" else ""}/${shownPath(segs)}"
            }.getOrDefault("***")

    private fun anonymize(url: HttpUrl): String = runCatching {
        val port = if (url.port != HttpUrl.defaultPort(url.scheme)) ":${url.port}" else ""
        val action = url.queryParameter("action")
        val query = when {
            url.querySize == 0 -> ""
            action != null -> "?action=$action&…"
            else -> "?…"
        }
        "${url.scheme}://${url.host}$port/${shownPath(url.pathSegments.filter { it.isNotEmpty() })}$query"
    }.getOrDefault("***")

    /** Las credenciales Xtream van en segmentos intermedios de la ruta: solo primero y último. */
    private fun shownPath(segs: List<String>): String = when {
        segs.size >= 3 -> "${segs.first()}/…/${segs.last()}"
        segs.size == 2 -> "${segs.first()}/${segs.last()}"
        segs.size == 1 -> segs.first()
        else -> ""
    }

    /** Rangos IPv4 publicados por Cloudflare (cloudflare.com/ips-v4). Sirve para LibVLC, donde no
     *  vemos cabeceras. IPv6 de Cloudflare: prefijos 2606:4700, 2803:f800, 2405:b500, 2405:8100,
     *  2a06:98c0, 2c0f:f248, 2400:cb00. */
    private val cloudflareV4 = listOf(
        "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22",
        "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20",
        "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
        "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22"
    ).map { cidr ->
        val (base, bits) = cidr.split('/')
        val mask = if (bits.toInt() == 0) 0 else (-1 shl (32 - bits.toInt()))
        ipv4ToInt(InetAddress.getByName(base)) and mask to mask
    }
    private val cloudflareV6Prefixes = listOf(
        "2606:4700", "2803:f800", "2405:b500", "2405:8100", "2a06:98c0", "2c0f:f248", "2400:cb00"
    )

    private fun cdnByIp(address: InetAddress): String? {
        if (address is Inet4Address) {
            val v = ipv4ToInt(address)
            return if (cloudflareV4.any { (net, mask) -> v and mask == net }) "Cloudflare" else null
        }
        val text = address.hostAddress?.lowercase() ?: return null
        return if (cloudflareV6Prefixes.any { text.startsWith(it) }) "Cloudflare" else null
    }

    private fun ipv4ToInt(address: InetAddress): Int =
        address.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
}

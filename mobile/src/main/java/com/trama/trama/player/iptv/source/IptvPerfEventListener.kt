package com.trama.trama.player.iptv.source

import com.trama.trama.core.net.NetTrace
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * V-6.x FASE 2A — `EventListener` de OkHttp para desglosar la parte de RED de la apertura HTTP
 * (DNS / TCP / TLS / envío de request / TTFB / headers). **SOLO log via [IptvPerf], no cambia
 * ninguna política de red.** Es la vía oficial de OkHttp para esta medición (no es instrumentación
 * invasiva: es un listener adjunto al `OkHttpClient.Builder`).
 *
 * Nota: la ausencia de `http_dns_start` / `http_tcp_start` antes de `http_conn_acquired` indica
 * **reutilización de conexión del pool** (keep-alive) — no hubo DNS/TCP/TLS nuevos.
 *
 * DIAGNÓSTICO (2026-09-16, "por qué LibVLC no sufre esto y Media3 sí"): cuando `dnsEnd` devuelve
 * varias IPs (`n>1`, típico detrás de un CDN/reseller con Cloudflare), OkHttp (`RouteSelector`)
 * intenta las direcciones **una detrás de otra, en el orden que dio el DNS** — si la primera
 * dirección está filtrada/no responde (frecuente si el proveedor exige VPN y alguna IP del pool
 * queda fuera de esa ruta), el intento fallido no expira hasta el timeout de conexión TCP (varios
 * segundos por SYN retransmission) antes de pasar a la siguiente. Eso encajaría exactamente con la
 * variabilidad observada (2,7s a 11,9s) y con el hueco de ~7,6s visto entre `http_tcp_start` y
 * `http_tls_start` en un test real. Hasta ahora **no se registraba `connectFailed`**, así que un
 * intento fallido por dirección era invisible en el log — con eso no se podía distinguir "una sola
 * conexión lenta" de "N intentos fallidos + 1 que funciona". Se añade [connectFailed] y se incluye
 * la IP concreta en `connectStart`/`connectFailed`/`connectEnd` para poder verlo directamente en el
 * próximo test. Si se confirma (varios `http_tcp_start`/`http_tcp_failed` con IPs distintas para la
 * misma `call=` antes del `http_tcp_end` bueno), es un problema real y arreglable del lado cliente:
 * OkHttp soporta "conexión en carrera"/reordenar `Dns` para probar direcciones en paralelo o
 * priorizar la familia que de verdad funciona, en vez de esperar el timeout completo de cada IP
 * muerta una por una — que es probablemente lo que LibVLC (u otra pila de red) ya hace distinto.
 *
 * `isLive`: si es del [IptvHttpDataSource] `liveClient`, notifica a
 * [IptvHttpDataSource.onLiveCallFinished] al terminar/fallar (V-6.x FASE 2D).
 */
internal class IptvPerfEventListener(private val isLive: Boolean = false) : EventListener() {

    private fun id(call: Call): String = Integer.toHexString(System.identityHashCode(call))
    private fun host(call: Call): String = call.request().url.host
    private fun source(): String = if (isLive) "stream-directo" else "stream-vod"

    override fun callStart(call: Call) = IptvPerf.http("http_call_start", id(call), host(call))

    override fun dnsStart(call: Call, domainName: String) =
        IptvPerf.http("http_dns_start", id(call), domainName)

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        IptvPerf.http(
            "http_dns_end", id(call), domainName,
            "n=${inetAddressList.size} ips=${inetAddressList.joinToString(",") { it.hostAddress ?: "?" }}"
        )
        NetTrace.dns(source(), domainName, inetAddressList)
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) =
        IptvPerf.http("http_tcp_start", id(call), host(call), "ip=${inetSocketAddress.address?.hostAddress ?: inetSocketAddress}")

    /** Intento de conexión a UNA dirección concreta que falló — antes invisible en el log. Ver
     *  KDoc de la clase: es la pieza que faltaba para confirmar/descartar el fallback secuencial
     *  entre IPs como causa de la variabilidad de tiempos. */
    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        ioe: IOException
    ) {
        IptvAddressHealth.markFailure(host(call), inetSocketAddress.address)
        NetTrace.tcpFailed(source(), host(call), inetSocketAddress.address?.hostAddress ?: "$inetSocketAddress", ioe)
        IptvPerf.http(
            "http_tcp_failed", id(call), host(call),
            "ip=${inetSocketAddress.address?.hostAddress ?: inetSocketAddress} err=${ioe.javaClass.simpleName}: ${ioe.message}"
        )
    }

    override fun secureConnectStart(call: Call) =
        IptvPerf.http("http_tls_start", id(call), host(call))

    override fun secureConnectEnd(call: Call, handshake: Handshake?) =
        IptvPerf.http("http_tls_end", id(call), host(call))

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?
    ) {
        IptvAddressHealth.markSuccess(host(call), inetSocketAddress.address)
        IptvPerf.http(
            "http_tcp_end", id(call), host(call),
            "ip=${inetSocketAddress.address?.hostAddress ?: inetSocketAddress} proto=$protocol"
        )
    }

    override fun connectionAcquired(call: Call, connection: Connection) =
        IptvPerf.http("http_conn_acquired", id(call), host(call))

    override fun requestHeadersEnd(call: Call, request: Request) =
        IptvPerf.http("http_req_sent", id(call), host(call))

    override fun responseHeadersStart(call: Call) =
        IptvPerf.http("http_ttfb", id(call), host(call))

    override fun responseHeadersEnd(call: Call, response: Response) =
        IptvPerf.http("http_headers", id(call), host(call), "status=${response.code}")

    override fun responseBodyStart(call: Call) =
        IptvPerf.http("http_body_start", id(call), host(call))

    override fun callFailed(call: Call, ioe: IOException) {
        IptvPerf.http("http_call_failed", id(call), host(call), "err=${ioe.javaClass.simpleName}: ${ioe.message}")
        if (isLive) IptvHttpDataSource.onLiveCallFinished(call, failed = true)
    }

    override fun callEnd(call: Call) {
        IptvPerf.http("http_call_end", id(call), host(call))
        if (isLive) IptvHttpDataSource.onLiveCallFinished(call, failed = false)
    }
}

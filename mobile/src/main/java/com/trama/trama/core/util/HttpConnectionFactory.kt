package com.trama.trama.core.util

import com.trama.trama.core.net.splitvpn.DestinationRecorder
import java.net.HttpURLConnection
import java.net.URI

/**
 * Fábrica de conexiones HTTP GET, compartida entre los cargadores de listas M3U (`M3ULoader`)
 * y de guía EPG (`EpgLoader`) — antes cada uno tenía su propia copia idéntica de esta
 * configuración salvo por la cabecera `Accept`.
 */
object HttpConnectionFactory {
    const val CONNECT_TIMEOUT_MS = 30_000
    const val READ_TIMEOUT_MS = 120_000

    fun openGetConnection(url: String, userAgent: String?, accept: String): HttpURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", PlaylistUserAgent.forHttp(userAgent))
        connection.setRequestProperty("Accept", accept)
        connection.requestMethod = "GET"
        return connection
    }

    /**
     * Registro de destinos para el split VPN (solo host, sin ruta ni query). `HttpURLConnection`
     * sigue las redirecciones por dentro: solo se conocen el host pedido y el FINAL (`connection.url`
     * tras el redirect), no los intermedios ni la IP. Llamar tras obtener `responseCode`.
     */
    fun noteDestination(component: String, requestedUrl: String, connection: HttpURLConnection, status: Int?) {
        if (!DestinationRecorder.enabled) return
        runCatching {
            DestinationRecorder.onUrlConnectionResult(component, requestedUrl, connection.url?.toString(), status)
        }
    }
}

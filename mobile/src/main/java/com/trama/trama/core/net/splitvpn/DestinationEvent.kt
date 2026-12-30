package com.trama.trama.core.net.splitvpn

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Un registro de `trama-destinos.jsonl` (esquema versión [SCHEMA_VERSION]). Una línea JSON por evento.
 *
 * Campos (todos los opcionales se omiten si no se conocen — **nunca se rellenan con suposiciones**):
 *  - `schema_version`, `event_id`, `timestamp` (UTC ISO-8601), `device`, `app_version`
 *  - `kind`: `http_hop` (un salto HTTP real observado por OkHttp), `dns` (resolución observada) o
 *    `request` (solo se conoce la URL pedida: LibVLC, `HttpURLConnection`, Glide…)
 *  - `source_component`, `resource_type`
 *  - `requested_host`: host de ESTE salto/petición
 *  - `destination_ip` + `ip_source`: `connection` = IP del socket realmente usado; `literal` = el
 *    host ya era una IP; `dns` no se usa aquí (las IP de DNS van en `resolved_ips`)
 *  - `http_status`, `redirect_to_host` (host de `Location` si es 3xx)
 *  - `redirect_chain`: hosts de los saltos vistos hasta este (incluido), `hop`: posición (0-based)
 *  - `final_host`: solo si este salto NO redirige (respuesta final conocida)
 *  - `resolved_ips`: solo en `kind=dns`; candidatas, NO garantizan cuál usará la conexión
 */
data class DestinationEvent(
    val kind: String,
    val sourceComponent: String,
    val resourceType: String,
    val requestedHost: String,
    val destinationIp: String? = null,
    val ipSource: String? = null,
    val httpStatus: Int? = null,
    val redirectToHost: String? = null,
    val redirectChain: List<String> = emptyList(),
    val hop: Int? = null,
    val finalHost: String? = null,
    val resolvedIps: List<String> = emptyList(),
) {
    /** Clave de deduplicación: dos eventos con la misma clave dicen lo mismo para el router. */
    fun dedupKey(): String = listOf(
        kind, sourceComponent, requestedHost, destinationIp.orEmpty(), redirectToHost.orEmpty(),
        finalHost.orEmpty(), resolvedIps.sorted().joinToString(",")
    ).joinToString("|")

    fun toJsonLine(eventId: String, nowMs: Long, device: String, appVersion: String): String {
        val o = JSONObject()
        o.put("schema_version", SCHEMA_VERSION)
        o.put("event_id", eventId)
        o.put("timestamp", formatTimestamp(nowMs))
        o.put("device", device)
        o.put("app_version", appVersion)
        o.put("kind", kind)
        o.put("source_component", sourceComponent)
        o.put("resource_type", resourceType)
        o.put("requested_host", requestedHost)
        destinationIp?.let { o.put("destination_ip", it) }
        ipSource?.let { o.put("ip_source", it) }
        httpStatus?.let { o.put("http_status", it) }
        redirectToHost?.let { o.put("redirect_to_host", it) }
        if (redirectChain.isNotEmpty()) o.put("redirect_chain", JSONArray(redirectChain))
        hop?.let { o.put("hop", it) }
        finalHost?.let { o.put("final_host", it) }
        if (resolvedIps.isNotEmpty()) o.put("resolved_ips", JSONArray(resolvedIps))
        return o.toString() // org.json no emite saltos de línea: una línea = un objeto
    }

    companion object {
        const val SCHEMA_VERSION = 1

        fun formatTimestamp(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(ms))
    }
}

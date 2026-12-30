package com.trama.trama.player.iptv.source

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * AJUSTE (2026-09-16, "por qué la primera conexión de Media3 es tan variable"): la instrumentación
 * de [IptvPerfEventListener] confirmó tramos de varios segundos en el TCP connect cuando un host
 * resuelve a varias IPs (típico detrás de un CDN/reseller con Cloudflare) y OkHttp las prueba una
 * detrás de otra en el orden que dio el DNS -- si la primera está filtrada o no responde, ese
 * intento fallido no expira hasta el timeout de conexión antes de pasar a la siguiente.
 *
 * Registro en memoria (solo dura lo que dura el proceso) de qué IP de qué host respondió o falló la
 * última vez que se intentó, para que [IptvHealthAwareDns] pueda probar primero las que se sabe que
 * funcionan. No es una política de reintentos ni cambia si OkHttp reintenta o cuántas veces -- solo
 * el ORDEN en el que prueba las direcciones que el DNS ya le dio.
 */
internal object IptvAddressHealth {

    /** Cuánto se considera "reciente" un fallo antes de dejar de penalizar esa IP -- si el problema
     *  era pasajero (el panel liberó la plaza, la ruta se recuperó), no queremos condenarla para
     *  siempre. No hace falta una TTL simétrica para los éxitos: mientras no haya un fallo MÁS
     *  reciente que los sustituya, se sigue confiando en la última IP que funcionó. */
    private const val UNHEALTHY_TTL_MS = 90_000L

    /** Cardinalidad esperada: unas pocas IPs por host activo a la vez. Si por lo que sea se
     *  desborda, se vacía entero en vez de mantener lógica de expulsión -- perder el historial de
     *  salud no rompe nada, solo se vuelve a aprender con los próximos intentos. */
    private const val MAX_ENTRIES = 64

    private data class Entry(val healthy: Boolean, val atMs: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun markSuccess(host: String, address: InetAddress?) = record(host, address, healthy = true)

    fun markFailure(host: String, address: InetAddress?) = record(host, address, healthy = false)

    /** `true` solo si el último intento contra esa IP de ese host falló y sigue dentro de
     *  [UNHEALTHY_TTL_MS] -- cualquier otro caso (sana, nunca vista, fallo ya caducado) es `false`. */
    fun isRecentlyUnhealthy(host: String, address: InetAddress): Boolean {
        val entry = entries[key(host, address)] ?: return false
        if (entry.healthy) return false
        return System.currentTimeMillis() - entry.atMs < UNHEALTHY_TTL_MS
    }

    private fun record(host: String, address: InetAddress?, healthy: Boolean) {
        val ip = address?.hostAddress ?: return
        if (entries.size > MAX_ENTRIES) entries.clear()
        entries[key(host, ip)] = Entry(healthy, System.currentTimeMillis())
    }

    private fun key(host: String, address: InetAddress?): String = key(host, address?.hostAddress.orEmpty())
    private fun key(host: String, ip: String): String = "$host|$ip"
}

/**
 * `Dns` de OkHttp que reordena (nunca descarta ninguna) las IPs que devuelve [delegate], dejando al
 * final las que [IptvAddressHealth] marcó como fallidas hace poco. Con un host que resuelve a varias
 * IPs y una está fallando, el siguiente zap prueba las demás direcciones ANTES que la mala, en vez de
 * tropezar otra vez con el mismo timeout de conexión que ya falló la vez anterior.
 *
 * `sortedBy` de Kotlin es un sort estable: entre direcciones con la misma salud, se conserva el
 * orden que dio el DNS -- esto solo mueve las conocidas como malas al final, no reordena el resto.
 */
internal class IptvHealthAwareDns(private val delegate: okhttp3.Dns = okhttp3.Dns.SYSTEM) : okhttp3.Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val resolved = delegate.lookup(hostname)
        if (resolved.size <= 1) return resolved
        return resolved.sortedBy { address -> if (IptvAddressHealth.isRecentlyUnhealthy(hostname, address)) 1 else 0 }
    }
}

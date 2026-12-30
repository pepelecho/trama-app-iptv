package com.trama.trama.player.vlc

import com.trama.trama.core.net.NetTrace
import com.trama.trama.core.util.TramaLog
import java.net.InetAddress
import java.net.URI
import kotlin.concurrent.thread

/**
 * Resuelve por adelantado (SOLO DNS) el host del stream mientras la Activity del
 * reproductor termina de montarse. Así la resolución de nombre no cuesta dentro de
 * la ruta crítica del primer arranque (donde el zapping ya la tiene cacheada por el
 * sistema y por eso va más rápido).
 *
 * No abre ninguna conexión ni descarga nada: los paneles IPTV limitan a 1 conexión
 * por cuenta, así que aquí solo se toca el resolver de DNS del sistema.
 */
object PlayerDnsWarmup {

    private const val TAG = "PlayerDnsWarmup"

    fun prefetch(url: String) {
        val host = runCatching { URI(url).host }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return

        // DEPURACIÓN (`Trama:Net`): abre la sección del canal; el `setMedia` del motor con la misma
        // URL justo después no abre otra, solo añade el motor.
        NetTrace.beginChannel("?", null, url)
        thread(name = "player-dns-warmup", isDaemon = true) {
            try {
                val startMs = System.currentTimeMillis()
                val addresses = InetAddress.getAllByName(host)
                TramaLog.d(
                    TAG,
                    "DNS $host -> ${addresses.size} dir. (${System.currentTimeMillis() - startMs}ms)"
                )
                NetTrace.dns("dns-prefetch", host, addresses.toList(), System.currentTimeMillis() - startMs)
            } catch (e: Exception) {
                TramaLog.d(TAG, "DNS prefetch falló para $host: ${e.message}")
                NetTrace.dnsFailed("dns-prefetch", host, e)
            }
        }
    }
}

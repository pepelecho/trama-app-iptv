package com.trama.trama.player.utils

import java.util.Locale

/**
 * Trackea fallos por canal de forma dinámica.
 * Sin hardcoding - funciona para CUALQUIER canal que presente problemas.
 */
class ChannelFailureTracker {

    data class ChannelStats(
        val url: String,
        var reconnectCount: Int = 0,
        var audioLossCount: Int = 0,
        var videoFreezeCount: Int = 0,
        var neverStartedCount: Int = 0,
        var bufferMultiplier: Float = 1.0f,
        var lastFailureTimeMs: Long = 0L
    )

    private val channelStats = mutableMapOf<String, ChannelStats>()

    /**
     * Normalizar URL para usar como clave (sin parámetros dinámicos)
     */
    private fun normalizeUrl(url: String): String {
        return url.substringBefore("?").lowercase()
    }

    fun recordReconnect(url: String) {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats.getOrPut(normalizedUrl) {
            ChannelStats(url = normalizedUrl)
        }
        stats.reconnectCount++
        stats.lastFailureTimeMs = System.currentTimeMillis()

        // Aumentar buffer cada 2 reconexiones
        if (stats.reconnectCount % 2 == 0) {
            increaseBuffer(stats)
        }
    }

    fun recordAudioLoss(url: String) {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats.getOrPut(normalizedUrl) {
            ChannelStats(url = normalizedUrl)
        }
        stats.audioLossCount++
        stats.lastFailureTimeMs = System.currentTimeMillis()

        // Aumentar buffer después de 3 pérdidas de audio
        if (stats.audioLossCount % 3 == 0) {
            increaseBuffer(stats)
        }
    }

    fun recordVideoFreeze(url: String) {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats.getOrPut(normalizedUrl) {
            ChannelStats(url = normalizedUrl)
        }
        stats.videoFreezeCount++
        stats.lastFailureTimeMs = System.currentTimeMillis()

        // Aumentar buffer después de cada congelación (muy crítico)
        increaseBuffer(stats)
    }

    fun recordNeverStarted(url: String) {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats.getOrPut(normalizedUrl) {
            ChannelStats(url = normalizedUrl)
        }
        stats.neverStartedCount++
        stats.lastFailureTimeMs = System.currentTimeMillis()
    }

    /**
     * Obtener multiplicador de buffer para un canal
     * 1.0 = buffer normal (400ms para live TV)
     * 1.5 = 600ms
     * 2.0 = 800ms
     * Máximo 2.0 para no hacerlo demasiado lento
     */
    fun getBufferMultiplier(url: String): Float {
        val normalizedUrl = normalizeUrl(url)
        return channelStats[normalizedUrl]?.bufferMultiplier ?: 1.0f
    }

    /**
     * Total de fallos para un canal (para decisiones de reconexión)
     */
    fun getTotalFailures(url: String): Int {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats[normalizedUrl] ?: return 0
        return stats.reconnectCount + stats.audioLossCount + stats.videoFreezeCount + stats.neverStartedCount
    }

    /**
     * ¿Este canal ha tenido problemas recientemente? (últimos 60 segundos)
     */
    fun isProblematicRecently(url: String): Boolean {
        val normalizedUrl = normalizeUrl(url)
        val stats = channelStats[normalizedUrl] ?: return false
        val now = System.currentTimeMillis()
        return (now - stats.lastFailureTimeMs) < 60_000L // 60 segundos
    }

    /**
     * Reset para un canal (cuando vuelve a funcionar bien)
     */
    fun resetChannel(url: String) {
        val normalizedUrl = normalizeUrl(url)
        channelStats.remove(normalizedUrl)
    }

    /**
     * Reset global (al reiniciar la app)
     */
    fun resetAll() {
        channelStats.clear()
    }

    private fun increaseBuffer(stats: ChannelStats) {
        stats.bufferMultiplier = (stats.bufferMultiplier + 0.25f).coerceAtMost(2.0f)
    }

    /**
     * Debug: ver estado de todos los canales
     */
    fun debugInfo(): String {
        return channelStats.values.joinToString("\n") { stats ->
            "Channel: ${stats.url}\n" +
                "  Reconnects: ${stats.reconnectCount}\n" +
                "  Audio Loss: ${stats.audioLossCount}\n" +
                "  Video Freezes: ${stats.videoFreezeCount}\n" +
                "  Never Started: ${stats.neverStartedCount}\n" +
                "  Buffer Multiplier: ${String.format(Locale.ROOT, "%.2f", stats.bufferMultiplier)}\n"
        }
    }
}

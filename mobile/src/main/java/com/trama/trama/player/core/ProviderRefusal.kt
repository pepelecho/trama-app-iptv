package com.trama.trama.player.core

import androidx.media3.datasource.HttpDataSource
import java.net.URI

/** El proveedor IPTV ha rechazado la petición (cuenta, sesión o límite), no es un corte de red. */
object ProviderRefusal {

    private val CODES = setOf(401, 403, 407, 429, 456, 458, 509)
    private val STREAM_PREFIXES = setOf("live", "movie", "series")

    fun isRefusal(httpStatus: Int?): Boolean = httpStatus != null && httpStatus in CODES

    /** Código HTTP del fallo, si lo hay (solo el motor Media3 lo conserva). */
    fun httpStatus(cause: Throwable?): Int? =
        generateSequence(cause) { it.cause }.take(10)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode

    /**
     * Dirección de inicio de sesión de la cuenta Xtream a la que pertenece [streamUrl], o `null`
     * si la URL no tiene una forma reconocible. Pedirla no ocupa ninguna conexión de vídeo.
     */
    fun accountLoginUrl(streamUrl: String): String? {
        val uri = runCatching { URI(streamUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val authority = uri.rawAuthority ?: return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }

        val query = uri.rawQuery.orEmpty().split('&')
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        var user = query["username"].orEmpty()
        var password = query["password"].orEmpty()

        if (user.isEmpty() || password.isEmpty()) {
            val first = segments.firstOrNull()?.lowercase()
            val account = when {
                first == "timeshift" && segments.size >= 6 -> segments.subList(1, 3)
                first in STREAM_PREFIXES && segments.size == 4 && isStreamFile(segments[3]) -> segments.subList(1, 3)
                segments.size == 3 && isStreamFile(segments[2]) && segments[2].substringBefore('.').length < 10 &&
                    !segments[2].endsWith(".m3u8") && segments[0].length > 1 && segments[1].length > 1 -> segments.subList(0, 2)
                else -> return null
            }
            user = account[0]
            password = account[1]
        }
        return "$scheme://$authority/player_api.php?username=$user&password=$password"
    }

    /** Los identificadores de Xtream son numéricos, con o sin extensión. */
    private fun isStreamFile(segment: String): Boolean =
        segment.substringBefore('.').let { id -> id.isNotEmpty() && id.all { it.isDigit() } }
}

package com.trama.trama.core.net.splitvpn

/**
 * Validación y saneado **puros** (sin red, sin DNS, sin Android) de los destinos que se registran
 * para el split VPN. Nunca llama a `InetAddress.getByName`: sobre un nombre arbitrario haría una
 * resolución DNS (bloqueante). Todo se decide mirando el texto.
 *
 * Solo se admite un *host* (nombre DNS o IPv4 literal). Nada de ruta, query, usuario ni
 * contraseña: ahí viajan las credenciales Xtream.
 */
object DestinationFilter {

    private const val MAX_HOST_LENGTH = 253
    private val LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

    /** Host de una URL (`http(s)://`), minúsculas y sin punto final. `null` si no es utilizable. */
    fun hostOfUrl(url: String): String? {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https" && scheme != "rtmp" && scheme != "rtsp") return null
        var authority = trimmed.substring(schemeEnd + 3)
        authority = authority.substringBefore('/').substringBefore('?').substringBefore('#')
        authority = authority.substringAfterLast('@') // descarta usuario:clave@
        if (authority.startsWith("[")) return null // IPv6 literal: el router solo enruta IPv4
        return sanitizeHost(authority.substringBefore(':'))
    }

    /** Devuelve el host normalizado o `null` si no es un nombre DNS / IPv4 válido y público. */
    fun sanitizeHost(raw: String?): String? {
        val host = raw?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        if (host.isEmpty() || host.length > MAX_HOST_LENGTH) return null
        if (isIpv4Literal(host)) return host.takeIf { isPublicIpv4(it) }
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            host.endsWith(".lan") || host.endsWith(".home.arpa") || host.endsWith(".internal")
        ) return null
        val labels = host.split('.')
        if (labels.size < 2) return null // nombre sin punto: red local
        if (!labels.all { LABEL.matches(it) }) return null
        // Un TLD totalmente numérico no es un nombre válido (sería una IP malformada).
        if (labels.last().all { it.isDigit() }) return null
        return host
    }

    /** IP pública (o `null`). Acepta solo IPv4 literal en notación decimal estándar. */
    fun sanitizeIp(raw: String?): String? {
        val ip = raw?.trim().orEmpty()
        return ip.takeIf { isIpv4Literal(it) && isPublicIpv4(it) }
    }

    fun isIpv4Literal(text: String): Boolean = parseIpv4(text) != null

    fun isPublicIpv4(text: String): Boolean {
        val o = parseIpv4(text) ?: return false
        val a = o[0]
        val b = o[1]
        return when {
            a == 0 || a == 10 || a == 127 -> false
            a == 100 && b in 64..127 -> false       // CGNAT
            a == 169 && b == 254 -> false           // link-local
            a == 172 && b in 16..31 -> false
            a == 192 && b == 168 -> false
            a == 192 && b == 0 && o[2] == 0 -> false // IETF
            a == 192 && b == 0 && o[2] == 2 -> false // TEST-NET-1
            a == 198 && (b == 18 || b == 19) -> false
            a == 198 && b == 51 && o[2] == 100 -> false
            a == 203 && b == 0 && o[2] == 113 -> false
            a >= 224 -> false                        // multicast + reservado + broadcast
            else -> true
        }
    }

    private fun parseIpv4(text: String): IntArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0..3) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            if (p.length > 1 && p[0] == '0') return null // sin ceros a la izquierda (ambiguo: octal)
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }
}

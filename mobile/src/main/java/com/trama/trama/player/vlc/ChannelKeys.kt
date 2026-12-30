package com.trama.trama.player.vlc

import androidx.core.net.toUri

object ChannelKeys {

    /**
     * Clave estable por canal: host + path sin query ni credenciales en la URL.
     * Ignora tokens de sesión para que el mismo canal conserve la preferencia de decoder.
     */
    fun fromUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        return runCatching {
            val uri = trimmed.toUri()
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path?.trimEnd('/').orEmpty()
            "$host$path"
        }.getOrDefault(trimmed.lowercase())
    }
}

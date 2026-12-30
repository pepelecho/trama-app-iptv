package com.trama.trama.core.util

import java.net.URI

object PlaylistUrlHelper {

    fun normalizeHttpUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return "http://$trimmed"
    }

    fun isValidServerUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false

        return try {
            val host = URI(normalizeHttpUrl(trimmed)).host
            !host.isNullOrEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun isValidM3uSource(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false

        if (trimmed.startsWith("file://", ignoreCase = true) || trimmed.startsWith("/")) {
            return true
        }

        return isValidServerUrl(trimmed)
    }

    fun isValidOptionalUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return true
        return isValidServerUrl(trimmed)
    }
}

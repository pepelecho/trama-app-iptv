package com.trama.trama.ui.player

import com.trama.trama.core.util.TramaLog

object PlaybackErrorMapper {

    private const val TAG = "PlaybackError"

    fun log(url: String, error: Throwable?) {
        TramaLog.e(
            TAG,
            "url=$url msg=${error?.message}",
            error
        )
    }

    fun userMessage(error: Throwable?): String {
        val message = error?.message?.lowercase().orEmpty()
        return when {
            message.contains("network") ||
                message.contains("connection") ||
                message.contains("timeout") ||
                message.contains("unable to connect") ->
                "No se pudo conectar con el servidor"

            message.contains("404") ||
                message.contains("403") ||
                message.contains("not found") ||
                message.contains("bad http") ->
                "La URL del canal no está disponible"

            message.contains("codec") ||
                message.contains("decoder") ||
                message.contains("unsupported") ->
                "Códec no compatible con este dispositivo"

            message.contains("parse") ||
                message.contains("format") ||
                message.contains("malformed") ->
                "Formato de stream no reconocido"

            error != null -> "Error de reproducción"
            else -> "Error de reproducción"
        }
    }
}

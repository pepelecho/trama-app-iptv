package com.trama.trama.player.core

import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de los últimos fallos de reproducción, para saber la causa cuando ya no queda logcat.
 * De la URL solo se guarda el servidor: usuario y contraseña van en la ruta.
 */
class PlaybackErrorLog(private val file: File, private val maxLines: Int = 200) {

    @Synchronized
    fun add(type: String, httpStatus: Int?, url: String, title: String?, error: String?, action: String) {
        runCatching {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val host = runCatching { URI(url).host }.getOrNull() ?: "-"
            val line = "$time $type http=${httpStatus ?: "-"} host=$host canal=\"${title.orEmpty()}\" " +
                "error=${error ?: "-"} accion=$action"
            val previous = if (file.exists()) file.readLines() else emptyList()
            file.writeText((previous + line).takeLast(maxLines).joinToString("\n", postfix = "\n"))
        }
    }
}

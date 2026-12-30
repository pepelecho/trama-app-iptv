package com.trama.trama.recording

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecordingFilenameBuilder {

    private val timestampFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun build(baseName: String, extension: String): String {
        val safe = sanitize(baseName)
        val timestamp = timestampFormat.format(Date())
        val ext = extension.trim().removePrefix(".")
        return "${safe}_${timestamp}.$ext"
    }

    private fun sanitize(value: String): String {
        val normalized = value.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.')
        return normalized.ifBlank { "grabacion" }.take(80)
    }
}

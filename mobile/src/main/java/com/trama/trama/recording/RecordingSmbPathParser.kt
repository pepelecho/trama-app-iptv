package com.trama.trama.recording

object RecordingSmbPathParser {

    data class ParsedUnc(
        val host: String,
        val share: String,
        val relativePathWithinShare: String
    )

    fun parse(uncPath: String): ParsedUnc? {
        val normalized = uncPath.trim().replace('/', '\\').trimStart('\\')
        if (normalized.isBlank()) return null
        val parts = normalized.split('\\').filter { it.isNotBlank() }
        if (parts.size < 3) return null
        val relativePath = parts.subList(2, parts.size).joinToString("\\")
        if (relativePath.isBlank()) return null
        return ParsedUnc(
            host = parts[0],
            share = parts[1],
            relativePathWithinShare = relativePath
        )
    }
}

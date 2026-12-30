package com.trama.trama.data.analysis

data class M3URawEntry(
    val attributes: Map<String, String>,
    val displayName: String,
    val url: String
)

object M3UParser {

    private const val EXTM3U_HEADER = "#EXTM3U"

    fun isM3uHeaderLine(line: String): Boolean {
        val trimmed = stripBom(line).trim()
        return trimmed.startsWith(EXTM3U_HEADER, ignoreCase = true)
    }

    private val attributePattern = Regex(
        """([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^,\s"]+))"""
    )

    /**
     * Streaming puro: cada entrada se entrega a [onEntry] en cuanto se completa su parseo, sin
     * acumular el fichero completo en una lista — quien
     * llama decide qué hacer con cada entrada (persistirla ya, agruparla, etc.) sin que este
     * parser retenga nada más allá de la entrada en curso.
     */
    fun parse(
        lines: Sequence<String>,
        onProgress: ((Int, Int) -> Unit)? = null,
        onEntry: (M3URawEntry) -> Unit
    ) {
        val iterator = lines.map { stripBom(it) }.iterator()
        var processedLines = 0

        while (iterator.hasNext()) {
            val line = iterator.next().trim()
            processedLines++

            if (!line.startsWith("#EXTINF:", ignoreCase = true)) continue

            val (_, inlinePart) = parseExtInfHeader(line)
            val attributeBuffer = StringBuilder(inlinePart)
            var displayName: String? = null

            while (iterator.hasNext()) {
                val current = stripBom(iterator.next()).trim()
                processedLines++

                if (current.isEmpty()) continue

                if (isMediaLine(current)) {
                    val attributes = parseAttributes(attributeBuffer.toString())
                    val name = resolveDisplayName(displayName, attributes, current)
                    onEntry(
                        M3URawEntry(
                            attributes = attributes,
                            displayName = name,
                            url = current
                        )
                    )

                    if (onProgress != null && processedLines % 500 == 0) {
                        onProgress(processedLines, processedLines)
                    }
                    break
                }

                if (current.startsWith("#")) continue

                if (isAttributeContinuationLine(current)) {
                    attributeBuffer.append(' ').append(current.trimEnd(','))
                } else {
                    displayName = current.trimEnd(',')
                }
            }
        }

        onProgress?.invoke(processedLines, processedLines)
    }

    private fun stripBom(line: String): String {
        return if (line.isNotEmpty() && line[0] == '\uFEFF') line.substring(1) else line
    }

    private fun parseExtInfHeader(line: String): Pair<String, String> {
        val content = line.substringAfter("#EXTINF:", missingDelimiterValue = line)
            .trimStart()
        if (content.isEmpty()) return "" to ""

        val delimiterIndex = content.indexOfFirst { it == ' ' || it == '\t' || it == ',' }
        if (delimiterIndex <= 0) return content to ""

        val duration = content.substring(0, delimiterIndex).trim()
        var rest = content.substring(delimiterIndex).trimStart()
        if (rest.startsWith(",")) {
            rest = rest.removePrefix(",").trimStart()
        }
        return duration to rest
    }

    private fun parseAttributes(raw: String): Map<String, String> {
        val attributes = linkedMapOf<String, String>()
        attributePattern.findAll(raw).forEach { match ->
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2]
                .ifEmpty { match.groupValues[3] }
                .ifEmpty { match.groupValues[4] }
            attributes[key] = value
        }

        val commaIndex = raw.lastIndexOf(',')
        if (commaIndex >= 0) {
            val displayName = raw.substring(commaIndex + 1).trim()
            if (displayName.isNotEmpty() && !displayName.contains('=')) {
                attributes.putIfAbsent("display-name", displayName)
            }
        } else if (raw.isNotEmpty() && !raw.contains('=')) {
            attributes["display-name"] = raw.trim()
        }

        return attributes
    }

    private fun resolveDisplayName(
        explicitName: String?,
        attributes: Map<String, String>,
        url: String
    ): String {
        return explicitName?.takeIf { it.isNotBlank() }
            ?: attributes["tvg-name"]
            ?: attributes["tvg_name"]
            ?: attributes["display-name"]
            ?: url
    }

    private fun isAttributeContinuationLine(line: String): Boolean {
        if (!line.contains('=')) return false
        return isAttributeLine(line)
    }

    private fun isAttributeLine(line: String): Boolean {
        if (!attributePattern.containsMatchIn(line)) return false
        if (line.contains("://")) return false
        return true
    }

    private fun isMediaLine(line: String): Boolean {
        if (line.isEmpty() || line.startsWith("#")) return false
        if (isAttributeLine(line)) return false

        if (line.contains("://")) return true
        if (line.startsWith("/")) return true

        return line.contains('?') ||
            line.contains('&') ||
            line.contains('/') ||
            line.matches(
                Regex("""(?i)^[\w@%.+-]+\.(ts|m3u8|mp4|mkv|avi|mpg|mpeg|mov|flv|webm)(\?.*)?$""")
            )
    }
}

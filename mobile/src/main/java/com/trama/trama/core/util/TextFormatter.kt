package com.trama.trama.core.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * Formateo de metadatos de catálogo (fechas, duración, ratings) compartido entre UI y repositorios.
 */
object TextFormatter {

    fun isNullOrPlaceholder(value: String?): Boolean =
        value.isNullOrBlank() || value.equals("null", ignoreCase = true)

    fun formatRating(apiRating: String, fallback: String? = null): String? {
        val rating = apiRating.takeIf { !isNullOrPlaceholder(it) && it != "0.0" }
            ?: fallback?.takeIf { !isNullOrPlaceholder(it) && it != "0.0" }
        return rating
    }

    fun formatYear(raw: String, fallback: String? = null): String? {
        if (!isNullOrPlaceholder(raw)) {
            return if (raw.contains("-")) raw.substringBefore("-") else raw
        }
        return fallback?.takeIf { !isNullOrPlaceholder(it) }
    }

    fun formatDuration(duration: String): String? {
        // "0": lo que devuelven algunos paneles mientras aún no han rellenado los metadatos.
        if (isNullOrPlaceholder(duration) || duration == "00:00:00" || duration.trim() == "0") return null
        if (!duration.contains(":")) return duration
        return try {
            val parts = duration.split(":")
            val hours = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val minutes = parts.getOrNull(1)?.toIntOrNull() ?: 0
            when {
                hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
                hours > 0 -> "${hours}h"
                minutes > 0 -> "${minutes}m"
                else -> null
            }
        } catch (_: Exception) {
            duration
        }
    }

    fun durationToMs(duration: String?): Long {
        if (isNullOrPlaceholder(duration)) return 0L
        val normalized = duration!!.trim()
        if (normalized == "00:00:00") return 0L

        if (normalized.contains(":")) {
            return runCatching {
                val parts = normalized.split(":")
                when (parts.size) {
                    3 -> {
                        val hours = parts[0].toLong()
                        val minutes = parts[1].toLong()
                        val seconds = parts[2].toLong()
                        ((hours * 60L + minutes) * 60L + seconds) * 1_000L
                    }
                    2 -> {
                        val minutes = parts[0].toLong()
                        val seconds = parts[1].toLong()
                        ((minutes * 60L) + seconds) * 1_000L
                    }
                    else -> 0L
                }
            }.getOrDefault(0L)
        }

        val hourMinute = Regex("""(\d+)\s*h(?:\s*(\d+)\s*m)?""", RegexOption.IGNORE_CASE)
            .find(normalized)
        if (hourMinute != null) {
            val hours = hourMinute.groupValues[1].toLongOrNull() ?: 0L
            val minutes = hourMinute.groupValues.getOrNull(2)?.toLongOrNull() ?: 0L
            return ((hours * 60L) + minutes) * 60_000L
        }

        val minutesOnly = Regex("""(\d+)\s*m""", RegexOption.IGNORE_CASE).find(normalized)
        if (minutesOnly != null) {
            val minutes = minutesOnly.groupValues[1].toLongOrNull() ?: return 0L
            return minutes * 60_000L
        }

        return normalized.toLongOrNull()?.times(60_000L) ?: 0L
    }

    fun normalizeExtension(primary: String?, fallback: String? = null): String {
        val value = primary.takeIf { !isNullOrPlaceholder(it) }
            ?: fallback?.takeIf { it.isNotBlank() }
            ?: "mp4"
        return value.removePrefix(".")
    }

    fun pickFirstNonBlank(vararg candidates: String?): String? =
        candidates.firstOrNull { !isNullOrPlaceholder(it) }

    /**
     * Imagen de fondo del detalle: usa `backdrop` si es una URL válida, si no cae a `cover`
     * (carátula). Punto único de esta regla — evita que el detalle quede sin imagen de fondo
     * cuando `backdrop` viene vacío o con el placeholder "null" en vez de null real.
     */
    fun resolveDetailBackdrop(backdrop: String?, cover: String?): String? =
        pickFirstNonBlank(backdrop, cover)

    /**
     * Normaliza `youtube_trailer` de Xtream a un id de vídeo de YouTube. Lo normal es que venga
     * ya como id ("zIy3ixhneCU"), pero algunos paneles mandan la URL entera
     * (watch?v=ID, youtu.be/ID, /embed/ID). Devuelve null si está vacío o no parece un id.
     */
    fun youtubeVideoId(raw: String?): String? {
        if (isNullOrPlaceholder(raw)) return null
        val value = raw!!.trim()
        val candidate = when {
            "v=" in value -> value.substringAfter("v=").substringBefore('&')
            "://" in value || value.startsWith("www.") ->
                value.substringBefore('?').trimEnd('/').substringAfterLast('/')
            else -> value
        }
        return candidate.takeIf { YOUTUBE_ID_REGEX.matches(it) }
    }

    private val YOUTUBE_ID_REGEX = Regex("[A-Za-z0-9_-]{6,20}")

    /**
     * Extrae la primera URL de imagen de un campo Xtream/TMDB que puede venir como string o como
     * array JSON (`backdrop_path: ["https://..."]`). `JSONObject.optString` sobre un array
     * devuelve "" y hacía perder el fanart horizontal.
     */
    fun firstImageUrl(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        return when (val value = json.opt(key)) {
            is String -> value.takeIf { !isNullOrPlaceholder(it) }
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    val candidate = value.optString(i).takeIf { !isNullOrPlaceholder(it) }
                    if (candidate != null) return candidate
                }
                null
            }
            else -> null
        }
    }
}

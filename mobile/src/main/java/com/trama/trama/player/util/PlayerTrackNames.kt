package com.trama.trama.player.util

object PlayerTrackNames {

    private val DISABLED_TRACK_NAME = Regex(
        pattern = "^(disable|disabled|off|none|null|n/?a|no subtitles?|sin subtitulos?)$",
        option = RegexOption.IGNORE_CASE
    )

    fun isDisabledPlaceholder(name: String?): Boolean {
        val normalized = name?.trim().orEmpty()
        if (normalized.isBlank()) return true
        return isExplicitDisableName(normalized)
    }

    fun isExplicitDisableName(name: String?): Boolean {
        val normalized = name?.trim().orEmpty()
        if (normalized.isBlank()) return false
        return DISABLED_TRACK_NAME.matches(normalized)
    }

    fun displayName(rawName: String?, fallback: String): String {
        val normalized = rawName?.trim().orEmpty()
        if (normalized.isBlank()) return fallback
        if (isExplicitDisableName(normalized)) return fallback
        return normalized
    }
}

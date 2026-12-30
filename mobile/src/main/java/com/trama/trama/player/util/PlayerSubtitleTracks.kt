package com.trama.trama.player.util

object PlayerSubtitleTracks {

    private val FORCED = Regex(
        pattern = """(?i)(forced|forzado|force|obligatoire|obligatoires|flag:forced|\[forced])"""
    )

    fun isForced(name: String?): Boolean = FORCED.containsMatchIn(name.orEmpty())

    fun isPlayable(name: String?): Boolean = !PlayerTrackNames.isExplicitDisableName(name)

    fun displayLabel(rawName: String?, trackId: Int): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isBlank()) return "Subtitle $trackId"
        if (PlayerTrackNames.isExplicitDisableName(trimmed)) return "Subtitle $trackId"

        val normalized = trimmed.replace(Regex("""\s+"""), " ")
        return when {
            isForced(normalized) && !normalized.contains("forced", ignoreCase = true) ->
                "$normalized (Forced)"
            else -> normalized
        }
    }

}

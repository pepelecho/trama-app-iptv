package com.trama.trama.data.sports

import java.util.Locale

object SportsChannelProvider {

    @Volatile
    private var logos: Map<String, String> = emptyMap()

    @Volatile
    private var logosByNormalizedKey: Map<String, String> = emptyMap()

    fun logoUrl(channelName: String): String? {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return null
        logos[trimmed]?.let { return it }
        return logosByNormalizedKey[normalizeKey(trimmed)]
    }

    fun update(logosByChannel: Map<String, String>) {
        logos = logosByChannel
        logosByNormalizedKey = logosByChannel.entries.associate { (name, url) ->
            normalizeKey(name) to url
        }
    }

    fun current(): Map<String, String> = logos

    private fun normalizeKey(name: String): String =
        name.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}

package com.trama.trama.data.epg

import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvDocument
import com.trama.trama.data.model.playlists.AnalyzedItem
import java.util.Locale

object EpgChannelMatcher {

    private val COUNTRY_PREFIX = Regex("^[a-z]{2,3}:\\s*")
    private val QUALITY_SUFFIX = Regex(
        "\\s+(hd|sd|fhd|uhd|4k|720|1080|1080i|1080p|2160p|hevc|h265|h264)\\b"
    )
    private val PUNCTUATION = Regex("[\\|/_]+")

    fun matchChannelId(item: AnalyzedItem, document: XmlTvDocument): String? {
        val channelById = document.channels.associateBy { it.id }
        val aliasToChannelId = buildAliasToChannelId(document.channels)
        val channelIdByNormalizedId = buildChannelIdByNormalizedId(channelById.keys)
        return matchChannelId(item, channelById, aliasToChannelId, channelIdByNormalizedId)
    }

    fun matchChannelId(
        item: AnalyzedItem,
        channelById: Map<String, XmlTvChannel>,
        aliasToChannelId: Map<String, String>,
        channelIdByNormalizedId: Map<String, String> = buildChannelIdByNormalizedId(channelById.keys)
    ): String? {
        candidateKeys(item).forEach { key ->
            channelById[key]?.let { return it.id }
            channelIdByNormalizedId[normalizeForMatch(key)]?.let { return it }
            aliasKeys(key).forEach { alias ->
                aliasToChannelId[alias]?.let { return it }
            }
        }
        return null
    }

    fun resolveEpgChannelRef(
        ref: String,
        channelById: Map<String, XmlTvChannel>,
        aliasToChannelId: Map<String, String>,
        channelIdByNormalizedId: Map<String, String> = buildChannelIdByNormalizedId(channelById.keys)
    ): String {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return ref

        channelById[trimmed]?.let { return trimmed }

        channelIdByNormalizedId[normalizeForMatch(trimmed)]?.let { return it }

        aliasKeys(trimmed).forEach { alias ->
            aliasToChannelId[alias]?.let { return it }
        }

        return trimmed
    }

    fun buildChannelIdByNormalizedId(channelIds: Collection<String>): Map<String, String> {
        val index = HashMap<String, String>(channelIds.size)
        channelIds.forEach { id ->
            index.putIfAbsent(normalizeForMatch(id), id)
        }
        return index
    }

    fun buildAliasToChannelId(channels: List<XmlTvChannel>): Map<String, String> {
        val index = linkedMapOf<String, String>()
        channels.forEach { channel ->
            registerAliases(index, channel.id, channel.id)
            channel.displayNames.forEach { displayName ->
                registerAliases(index, displayName, channel.id)
            }
        }
        return index
    }

    fun candidateKeys(item: AnalyzedItem): List<String> {
        val keys = linkedSetOf<String>()
        listOfNotNull(item.tvgId, item.tvgName, item.name).forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            keys += trimmed
            keys += aliasKeys(trimmed)
        }
        return keys.toList()
    }

    /**
     * Claves contra `epg_aliases.aliasNormalized`. [candidateKeys] incluye el valor crudo
     * (útil para matching en memoria contra ids XMLTV), pero Room solo indexa la forma
     * normalizada — y aplicar [aliasKeys] otra vez sobre cada [candidateKeys] duplicaba
     * consultas (`EpgRoomEngine.resolveChannelId`).
     */
    fun roomAliasKeys(item: AnalyzedItem): List<String> {
        val keys = linkedSetOf<String>()
        listOfNotNull(item.tvgId, item.tvgName, item.name).forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            keys += aliasKeys(trimmed)
        }
        return keys.toList()
    }

    fun aliasKeys(value: String): Set<String> {
        val normalized = normalizeForMatch(value)
        if (normalized.isEmpty()) return emptySet()

        val keys = linkedSetOf(normalized)
        val withoutQuality = stripQualitySuffix(normalized)
        if (withoutQuality.isNotEmpty()) {
            keys += withoutQuality
        }
        return keys
    }

    fun normalize(value: String): String = normalizeForMatch(value)

    fun normalizeForMatch(value: String): String {
        return value.trim()
            .lowercase(Locale.ROOT)
            .replace('.', ' ')
            .replace(PUNCTUATION, " ")
            .replace(COUNTRY_PREFIX, "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun registerAliases(
        index: MutableMap<String, String>,
        alias: String,
        channelId: String
    ) {
        aliasKeys(alias).forEach { key ->
            index.putIfAbsent(key, channelId)
        }
    }

    private fun stripQualitySuffix(value: String): String {
        return value.replace(QUALITY_SUFFIX, "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

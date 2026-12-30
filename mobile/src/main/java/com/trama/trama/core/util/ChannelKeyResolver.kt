package com.trama.trama.core.util

import com.trama.trama.data.model.playlists.AnalyzedItem

object ChannelKeyResolver {

    fun itemKey(item: AnalyzedItem): String {
        val streamId = item.streamId?.trim().orEmpty()
        return when {
            streamId.isNotEmpty() -> streamId
            !item.url.isNullOrBlank() -> item.url.trim()
            else -> item.name.trim().lowercase()
        }
    }

    fun compositeKey(playlistId: Long, item: AnalyzedItem): String {
        return "$playlistId:${itemKey(item)}"
    }

    fun parseCompositeChannelId(channelId: String): Pair<Long, String>? {
        val separator = channelId.indexOf(':')
        if (separator <= 0) return null
        val playlistId = channelId.substring(0, separator).toLongOrNull() ?: return null
        val itemKey = channelId.substring(separator + 1).trim()
        if (itemKey.isEmpty()) return null
        return playlistId to itemKey
    }
}

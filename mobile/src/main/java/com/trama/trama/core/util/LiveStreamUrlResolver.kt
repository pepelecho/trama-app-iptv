package com.trama.trama.core.util

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.remote.xtream.XtreamStreamUrls

object LiveStreamUrlResolver {

    fun resolve(playlist: PlaylistEntity?, item: AnalyzedItem): String? =
        resolveAlternatives(playlist, item).firstOrNull()

    fun resolveAlternatives(playlist: PlaylistEntity?, item: AnalyzedItem): List<String> {
        if (playlist == null) {
            return listOfNotNull(item.url?.trim()?.takeIf { it.isNotBlank() })
        }
        return when (playlist.type) {
            PlaylistType.M3U -> listOfNotNull(item.url?.trim()?.takeIf { it.isNotBlank() })
            PlaylistType.XTREAM -> resolveXtreamAlternatives(playlist, item)
        }
    }

    private fun resolveXtreamAlternatives(
        playlist: PlaylistEntity,
        item: AnalyzedItem
    ): List<String> {
        val streamId = item.streamId?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val serverUrl = playlist.serverUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val username = playlist.username?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val password = playlist.password.orEmpty()
        val preferred = playlist.outputFormat ?: OutputFormat.TS

        return OutputFormat.entries
            .sortedWith(compareBy { if (it == preferred) 0 else 1 })
            .map { format ->
                XtreamStreamUrls.live(
                    serverUrl = serverUrl,
                    username = username,
                    password = password,
                    streamId = streamId,
                    format = format
                )
            }
            .distinct()
    }
}

package com.trama.trama.ui.player

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.ui.player.model.PlayerChannelItem

internal data class CatchupCredentials(
    val playlist: PlaylistEntity,
    val streamId: String
)

internal suspend fun resolveCatchupCredentials(
    channel: PlayerChannelItem,
    playlistRepository: PlaylistRepository
): CatchupCredentials? {
    var playlistId = channel.playlistId
    var streamId = channel.streamId?.trim()?.takeIf { it.isNotBlank() }

    if (playlistId == null || streamId == null) {
        ChannelKeyResolver.parseCompositeChannelId(channel.channelId)?.let { (parsedPlaylistId, itemKey) ->
            if (playlistId == null) playlistId = parsedPlaylistId
            if (streamId == null) streamId = itemKey
        }
    }

    val resolvedPlaylistId = playlistId ?: return null
    val resolvedStreamId = streamId ?: return null
    val playlist = playlistRepository.getPlaylistById(resolvedPlaylistId) ?: return null
    return CatchupCredentials(playlist = playlist, streamId = resolvedStreamId)
}

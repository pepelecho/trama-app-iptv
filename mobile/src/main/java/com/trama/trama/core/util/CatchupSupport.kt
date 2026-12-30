package com.trama.trama.core.util

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.CatchupType
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.AnalyzedItem

object CatchupSupport {

    fun isPlaylistCatchupEnabled(playlist: PlaylistEntity?): Boolean =
        playlist?.catchupType == CatchupType.XTREAM_CODES &&
            playlist.type == PlaylistType.XTREAM

    fun channelHasCatchup(playlist: PlaylistEntity?, item: AnalyzedItem): Boolean {
        if (!isPlaylistCatchupEnabled(playlist)) return false
        return when (playlist!!.type) {
            PlaylistType.XTREAM -> item.hasXtreamArchive()
            PlaylistType.M3U -> item.hasM3uCatchup()
        }
    }

    private fun AnalyzedItem.hasXtreamArchive(): Boolean {
        val archive = extraAttributes["tv_archive"]?.trim().orEmpty()
        if (archive == "1") return true
        return archive.toIntOrNull()?.let { it > 0 } == true
    }

    private fun AnalyzedItem.hasM3uCatchup(): Boolean {
        val type = catchupType?.trim()?.lowercase().orEmpty()
        return type.isNotBlank() && type != "none"
    }
}

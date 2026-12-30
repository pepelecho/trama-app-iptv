package com.trama.trama.core.util

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.local.enums.OutputFormat
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveStreamUrlResolverTest {

    @Test
    fun m3u_usesUrlFromPlaylistLine() {
        val playlist = m3uPlaylist()
        val item = AnalyzedItem(
            name = "Canal 1",
            type = ContentType.LIVE,
            url = "http://cdn.example.com/stream1.ts"
        )

        assertEquals(
            "http://cdn.example.com/stream1.ts",
            LiveStreamUrlResolver.resolve(playlist, item)
        )
    }

    @Test
    fun xtream_reconstructsFromStreamIdAndFormat() {
        val playlist = xtreamPlaylist(OutputFormat.TS_LIVE)
        val item = AnalyzedItem(
            name = "Canal 1",
            type = ContentType.LIVE,
            url = "http://ignored.example.com/wrong.ts",
            streamId = "999"
        )

        assertEquals(
            "http://server.example.com/live/user/pass/999.ts",
            LiveStreamUrlResolver.resolve(playlist, item)
        )
    }

    @Test
    fun xtream_returnsNullWithoutStreamId() {
        val playlist = xtreamPlaylist(OutputFormat.TS)
        val item = AnalyzedItem(
            name = "Canal 1",
            type = ContentType.LIVE,
            url = "http://cdn.example.com/stream1.ts"
        )

        assertNull(LiveStreamUrlResolver.resolve(playlist, item))
    }

    private fun m3uPlaylist() = PlaylistEntity(
        name = "M3U",
        type = PlaylistType.M3U,
        m3uUrl = "http://example.com/list.m3u",
        createdAt = 0L,
        logoPriority = LogoPriority.PLAYLIST_FIRST
    )

    private fun xtreamPlaylist(format: OutputFormat) = PlaylistEntity(
        name = "Xtream",
        type = PlaylistType.XTREAM,
        serverUrl = "http://server.example.com",
        username = "user",
        password = "pass",
        outputFormat = format,
        createdAt = 0L,
        logoPriority = LogoPriority.PLAYLIST_FIRST
    )
}

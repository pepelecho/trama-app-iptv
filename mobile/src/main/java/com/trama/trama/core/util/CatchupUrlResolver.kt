package com.trama.trama.core.util

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.local.enums.PlaylistType
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.remote.xtream.XtreamStreamUrls
import kotlin.math.ceil

object CatchupUrlResolver {

    fun resolve(
        playlist: PlaylistEntity?,
        item: AnalyzedItem,
        programStartMs: Long,
        programEndMs: Long,
        epgTimeShiftMinutes: Int = 0
    ): String? {
        if (playlist == null || !CatchupSupport.channelHasCatchup(playlist, item)) return null
        val streamId = item.streamId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return resolve(
            playlist = playlist,
            streamId = streamId,
            programStartMs = programStartMs,
            programEndMs = programEndMs,
            epgTimeShiftMinutes = epgTimeShiftMinutes
        )
    }

    fun resolve(
        playlist: PlaylistEntity?,
        streamId: String,
        programStartMs: Long,
        programEndMs: Long,
        epgTimeShiftMinutes: Int = 0
    ): String? = resolveAlternatives(
        playlist = playlist,
        streamId = streamId,
        programStartMs = programStartMs,
        programEndMs = programEndMs,
        epgTimeShiftMinutes = epgTimeShiftMinutes
    ).firstOrNull()

    /**
     * Variantes de URL (formato y zona horaria). Muchos proveedores Xtream devuelven 404
     * si la hora no coincide con la del servidor o si usan la ruta /timeshift/ en lugar de timeshift.php.
     */
    fun resolveAlternatives(
        playlist: PlaylistEntity?,
        streamId: String,
        programStartMs: Long,
        programEndMs: Long,
        epgTimeShiftMinutes: Int = 0
    ): List<String> {
        if (playlist == null || !CatchupSupport.isPlaylistCatchupEnabled(playlist)) return emptyList()
        if (playlist.type != PlaylistType.XTREAM) return emptyList()
        val serverUrl = playlist.serverUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val username = playlist.username?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val password = playlist.password.orEmpty()
        val id = streamId.trim().takeIf { it.isNotBlank() } ?: return emptyList()
        val serverStartMs = CatchupArchiveWindow.serverCatchupStartMs(
            programStartMs = programStartMs,
            playlist = playlist,
            epgTimeShiftMinutes = epgTimeShiftMinutes
        )
        val durationMinutes = programDurationMinutes(programStartMs, programEndMs)
        return XtreamStreamUrls.catchupAlternatives(
            serverUrl = serverUrl,
            username = username,
            password = password,
            streamId = id,
            startTimeMs = serverStartMs,
            durationMinutes = durationMinutes
        )
    }

    private fun programDurationMinutes(programStartMs: Long, programEndMs: Long): Int {
        val durationMs = (programEndMs - programStartMs).coerceAtLeast(60_000L)
        return ceil(durationMs / 60_000.0).toInt().coerceAtLeast(1)
    }
}

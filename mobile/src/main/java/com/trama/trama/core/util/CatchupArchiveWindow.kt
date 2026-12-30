package com.trama.trama.core.util

import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.ui.content.model.TvProgram

/**
 * Ventana de catch-up disponible según configuración de lista y datos del canal.
 */
object CatchupArchiveWindow {

    private const val DAY_MS = 86_400_000L
    private const val DEFAULT_ARCHIVE_DAYS = 1

    fun channelArchiveDays(item: AnalyzedItem): Int {
        val durationRaw = parseArchiveDuration(item.extraAttributes["tv_archive_duration"])
        if (durationRaw > 0) return durationRaw
        val archiveFlag = item.extraAttributes["tv_archive"]?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        if (archiveFlag > 1) return normalizeArchiveDuration(archiveFlag)
        return 0
    }

    fun effectiveArchiveDays(playlist: PlaylistEntity?, channelDays: Int): Int {
        val channel = channelDays.coerceAtLeast(0)
        val playlistDays = playlist?.catchupDurationDays?.coerceAtLeast(0) ?: 0
        return when {
            channel > 0 && playlistDays > 0 -> maxOf(channel, playlistDays)
            channel > 0 -> channel
            playlistDays > 0 -> playlistDays
            else -> DEFAULT_ARCHIVE_DAYS
        }
    }

    private fun parseArchiveDuration(raw: String?): Int {
        val value = raw?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: return 0
        return normalizeArchiveDuration(value)
    }

    /** Xtream suele devolver días; algunos paneles envían horas (p. ej. 168 = 7 días). */
    private fun normalizeArchiveDuration(value: Int): Int = when {
        value in 1..30 -> value
        value > 30 -> (value + 23) / 24
        else -> 0
    }

    fun startOffsetMs(playlist: PlaylistEntity?): Long =
        (playlist?.catchupOffsetSeconds ?: 0).coerceAtLeast(0) * 1000L

    /**
     * Hora de inicio para la URL del servidor: revierte el desfase de la guía EPG
     * (solo afecta a la presentación) y aplica el offset de catch-up de la lista.
     */
    fun serverCatchupStartMs(
        programStartMs: Long,
        playlist: PlaylistEntity?,
        epgTimeShiftMinutes: Int = 0
    ): Long {
        val withoutEpgShift = programStartMs - epgTimeShiftMinutes * 60_000L
        return withoutEpgShift + startOffsetMs(playlist)
    }

    fun archiveStartMs(
        playlist: PlaylistEntity?,
        channelDays: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Long? {
        if (playlist == null || !CatchupSupport.isPlaylistCatchupEnabled(playlist)) return null
        val days = effectiveArchiveDays(playlist, channelDays)
        return nowMs - days * DAY_MS
    }

    fun hasValidProgramTimes(program: TvProgram): Boolean =
        program.startTime > 0L && program.endTime > program.startTime

    fun isProgramInArchive(
        program: TvProgram,
        archiveStartMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = hasValidProgramTimes(program) &&
        program.startTime >= archiveStartMs &&
        program.startTime < nowMs

}

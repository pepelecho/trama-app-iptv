package com.trama.trama.ui.player

import com.trama.trama.core.util.CatchupUrlResolver
import com.trama.trama.data.local.entities.PlaylistEntity
import com.trama.trama.ui.content.model.TvProgram

/**
 * Estado y cálculos para catch-up / timeshift Xtream.
 * El seek recarga la URL timeshift en el instante de wall-clock deseado.
 */
class PlayerCatchupState(
    var programStartMs: Long = 0L,
    var programEndMs: Long = 0L,
    var streamStartMs: Long = 0L,
    var isTimeshiftActive: Boolean = false,
    var archiveStartMs: Long = 0L,
    var archiveDurationDays: Int = 0
) {
    private companion object {
        private const val DAY_MS = 86_400_000L
    }

    private fun resolvedArchiveStartMs(nowMs: Long = System.currentTimeMillis()): Long = when {
        archiveDurationDays > 0 -> nowMs - archiveDurationDays * DAY_MS
        archiveStartMs > 0L -> archiveStartMs
        else -> 0L
    }
    val hasProgramWindow: Boolean
        get() = programStartMs > 0L && programEndMs > programStartMs

    val canSeekCatchup: Boolean
        get() = hasProgramWindow || archiveDurationDays > 0 || archiveStartMs > 0L

    fun programEndBound(nowMs: Long = System.currentTimeMillis()): Long =
        minOf(programEndMs, nowMs).coerceAtLeast(programStartMs)

    fun programDurationMs(nowMs: Long = System.currentTimeMillis()): Long =
        (programEndBound(nowMs) - programStartMs).coerceAtLeast(0L)

    fun programPositionMs(
        playerPositionMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Long = (currentWallClockMs(playerPositionMs, nowMs) - programStartMs)
        .coerceIn(0L, programDurationMs(nowMs))

    fun wallClockFromProgramPosition(
        positionMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Long = (programStartMs + positionMs).coerceIn(programStartMs, programEndBound(nowMs))

    fun archiveStartBound(nowMs: Long = System.currentTimeMillis()): Long = resolvedArchiveStartMs(nowMs)

    fun syncProgramWindow(channel: com.trama.trama.ui.player.model.PlayerChannelItem) {
        if (channel.currentProgramStartEpochMs <= 0L ||
            channel.currentProgramEndEpochMs <= channel.currentProgramStartEpochMs
        ) {
            return
        }
        if (!hasProgramWindow || channel.currentProgramStartEpochMs != programStartMs) {
            programStartMs = channel.currentProgramStartEpochMs
            programEndMs = channel.currentProgramEndEpochMs
            if (!isTimeshiftActive) {
                streamStartMs = programStartMs
            }
        } else if (channel.currentProgramEndEpochMs > programEndMs) {
            programEndMs = channel.currentProgramEndEpochMs
        }
    }

    fun resetForLive(channel: com.trama.trama.ui.player.model.PlayerChannelItem) {
        isTimeshiftActive = false
        programStartMs = channel.currentProgramStartEpochMs
        programEndMs = channel.currentProgramEndEpochMs
        streamStartMs = programStartMs
    }

    fun resetProgramWindow() {
        programStartMs = 0L
        programEndMs = 0L
        streamStartMs = 0L
        isTimeshiftActive = false
    }

    fun playbackEndMs(nowMs: Long = System.currentTimeMillis()): Long = when {
        resolvedArchiveStartMs(nowMs) > 0L && !isTimeshiftActive -> nowMs
        else -> minOf(programEndMs, nowMs).coerceAtLeast(effectiveProgramStartMs(nowMs))
    }

    private fun effectiveProgramStartMs(nowMs: Long = System.currentTimeMillis()): Long {
        val archiveStart = resolvedArchiveStartMs(nowMs)
        return if (archiveStart > 0L) maxOf(programStartMs, archiveStart) else programStartMs
    }

    fun seekOriginMs(epgPrograms: List<TvProgram>, nowMs: Long = System.currentTimeMillis()): Long {
        val archiveStart = resolvedArchiveStartMs(nowMs)
        if (archiveStart > 0L) return archiveStart
        val earliestProgram = epgPrograms.minOfOrNull { it.startTime }
        return when {
            earliestProgram != null && earliestProgram < programStartMs -> earliestProgram
            else -> programStartMs
        }
    }

    fun seekDurationMs(epgPrograms: List<TvProgram>, nowMs: Long = System.currentTimeMillis()): Long {
        val archiveStart = resolvedArchiveStartMs(nowMs)
        return if (archiveStart > 0L) {
            (nowMs - archiveStart).coerceAtLeast(0L)
        } else {
            (playbackEndMs(nowMs) - seekOriginMs(epgPrograms, nowMs)).coerceAtLeast(0L)
        }
    }

    fun currentWallClockMs(
        playerPositionMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Long = when {
        !hasProgramWindow -> nowMs
        isTimeshiftActive -> streamStartMs + playerPositionMs.coerceAtLeast(0L)
        else -> nowMs
    }

    fun seekPositionMs(
        playerPositionMs: Long,
        epgPrograms: List<TvProgram>,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val origin = seekOriginMs(epgPrograms)
        val duration = seekDurationMs(epgPrograms, nowMs)
        return (currentWallClockMs(playerPositionMs, nowMs) - origin).coerceIn(0L, duration)
    }

    fun earliestSeekMs(epgPrograms: List<TvProgram>, nowMs: Long = System.currentTimeMillis()): Long {
        val archiveStart = resolvedArchiveStartMs(nowMs)
        if (archiveStart > 0L) return archiveStart
        return seekOriginMs(epgPrograms, nowMs)
    }

    fun buildUrlAtWallClock(
        playlist: PlaylistEntity?,
        streamId: String?,
        wallClockMs: Long,
        epgTimeShiftMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        if (playlist == null || streamId.isNullOrBlank() || !canSeekCatchup) return null
        val archiveStart = resolvedArchiveStartMs(nowMs)
        if (archiveStart > 0L && wallClockMs < archiveStart) return null
        val endMs = playbackEndMs(nowMs)
        val startMs = wallClockMs.coerceAtMost(endMs)
        if (startMs >= endMs) return null
        return CatchupUrlResolver.resolve(
            playlist = playlist,
            streamId = streamId,
            programStartMs = startMs,
            programEndMs = endMs,
            epgTimeShiftMinutes = epgTimeShiftMinutes
        )
    }

    fun applyTimeshiftAt(wallClockMs: Long) {
        isTimeshiftActive = true
        streamStartMs = wallClockMs
    }

}


package com.trama.trama.ui.player

import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.home.HomeLiveTimeFormatter
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * Búsquedas puras delegadas en [TvProgramSchedule] (fuente única, compartida con Inicio, TV y la
 * guía) — este objeto se queda solo con lo que sí depende de [PlayerChannelItem].
 */
object PlayerChannelProgramSchedule {

    fun programAt(programs: List<TvProgram>, timeMs: Long): TvProgram? =
        TvProgramSchedule.programAt(programs, timeMs)

    fun nextProgramAfter(programs: List<TvProgram>, timeMs: Long): TvProgram? =
        TvProgramSchedule.nextProgramAfter(programs, timeMs)

    fun previousProgramBefore(programs: List<TvProgram>, timeMs: Long): TvProgram? =
        TvProgramSchedule.previousProgramBefore(programs, timeMs)

    fun nextCatchupProgramAfter(
        programs: List<TvProgram>,
        timeMs: Long,
        archiveStartMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): TvProgram? = TvProgramSchedule.nextCatchupProgramAfter(programs, timeMs, archiveStartMs, nowMs)

    fun previousCatchupProgramBefore(
        programs: List<TvProgram>,
        timeMs: Long,
        archiveStartMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): TvProgram? = TvProgramSchedule.previousCatchupProgramBefore(programs, timeMs, archiveStartMs, nowMs)

    fun isCurrentlyAiring(program: TvProgram, nowMs: Long = System.currentTimeMillis()): Boolean =
        TvProgramSchedule.isCurrentlyAiring(program, nowMs)

    fun apply(channel: PlayerChannelItem, programs: List<TvProgram>): PlayerChannelItem =
        applyAtWallClock(channel, programs, System.currentTimeMillis())

    fun applyAtWallClock(
        channel: PlayerChannelItem,
        programs: List<TvProgram>,
        wallClockMs: Long
    ): PlayerChannelItem {
        if (programs.isEmpty()) return channel

        val sorted = programs.sortedBy { it.startTime }
        val current = programAt(sorted, wallClockMs)
        val next = current?.let { program ->
            sorted.firstOrNull { it.startTime >= program.endTime }
        } ?: nextProgramAfter(sorted, wallClockMs)

        return channel.copy(
            programTitle = current?.name?.takeIf { it.isNotBlank() } ?: channel.programTitle,
            programDescription = current?.description?.trim()?.takeIf { it.isNotBlank() }
                ?: channel.programDescription,
            programTime = current?.let { HomeLiveTimeFormatter.formatRange(it.startTime, it.endTime) }
                ?: channel.programTime,
            nextProgramTitle = next?.name?.trim().orEmpty(),
            nextProgramTime = next?.let { HomeLiveTimeFormatter.formatRange(it.startTime, it.endTime) }.orEmpty(),
            currentProgramStartEpochMs = current?.startTime ?: channel.currentProgramStartEpochMs,
            currentProgramEndEpochMs = current?.endTime ?: channel.currentProgramEndEpochMs,
            epgPrograms = programs
        )
    }
}

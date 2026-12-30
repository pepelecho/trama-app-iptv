package com.trama.trama.ui.player

import com.trama.trama.ui.content.model.TvProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerChannelProgramScheduleTest {

    private val programs = listOf(
        program("1", start = 1_000L, end = 2_000L),
        program("2", start = 2_000L, end = 3_000L),
        program("3", start = 3_000L, end = 4_000L)
    )

    @Test
    fun previousProgramBefore_returnsProgramEndingBeforeCurrent() {
        val previous = PlayerChannelProgramSchedule.previousProgramBefore(programs, timeMs = 2_500L)
        assertEquals("1", previous?.name)
    }

    @Test
    fun nextCatchupProgramAfter_skipsFuturePrograms() {
        val futureOnly = listOf(
            program("future", start = 9_000L, end = 10_000L)
        )
        val next = PlayerChannelProgramSchedule.nextCatchupProgramAfter(
            programs = futureOnly,
            timeMs = 1_000L,
            archiveStartMs = 0L,
            nowMs = 5_000L
        )
        assertNull(next)
    }

    @Test
    fun isCurrentlyAiring_detectsLiveProgram() {
        val live = program("live", start = 1_000L, end = 4_000L)
        assertEquals(true, PlayerChannelProgramSchedule.isCurrentlyAiring(live, nowMs = 2_500L))
        assertEquals(false, PlayerChannelProgramSchedule.isCurrentlyAiring(live, nowMs = 4_000L))
        assertEquals(false, PlayerChannelProgramSchedule.isCurrentlyAiring(live, nowMs = 500L))
    }

    @Test
    fun programDuration_usesCurrentProgramBounds() {
        val state = PlayerCatchupState(
            programStartMs = 1_000L,
            programEndMs = 4_000L,
            isTimeshiftActive = true,
            streamStartMs = 2_000L
        )
        assertEquals(3_000L, state.programDurationMs(nowMs = 5_000L))
        assertEquals(1_000L, state.programPositionMs(playerPositionMs = 0L, nowMs = 5_000L))
        assertEquals(3_000L, state.wallClockFromProgramPosition(3_000L, nowMs = 5_000L))
    }

    private fun program(name: String, start: Long, end: Long): TvProgram = TvProgram(
        name = name,
        description = null,
        startTime = start,
        endTime = end
    )
}

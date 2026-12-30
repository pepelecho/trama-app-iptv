package com.trama.trama.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCatchupStateTest {

    @Test
    fun hasProgramWindow_acceptsValidEpochRange() {
        val state = PlayerCatchupState(
            programStartMs = 1_700_000_000_000L,
            programEndMs = 1_700_000_360_000L
        )
        assertTrue(state.hasProgramWindow)
        assertTrue(state.canSeekCatchup)
    }

    @Test
    fun hasProgramWindow_rejectsInvalidRange() {
        val state = PlayerCatchupState(
            programStartMs = 0L,
            programEndMs = 1_700_000_360_000L
        )
        assertFalse(state.hasProgramWindow)
    }

    @Test
    fun canSeekCatchup_allowsArchiveOnlyChannels() {
        val state = PlayerCatchupState(archiveDurationDays = 7)
        assertFalse(state.hasProgramWindow)
        assertTrue(state.canSeekCatchup)
    }
}

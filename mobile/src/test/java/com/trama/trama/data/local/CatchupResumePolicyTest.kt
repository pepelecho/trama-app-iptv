package com.trama.trama.data.local

import com.trama.trama.data.local.CatchupResumePolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class CatchupResumePolicyTest {

    private val start = 1_000_000L
    private val end = start + 3_000_000L

    @Test
    fun middleOfProgram_isSaved() {
        assertEquals(Decision.SAVE, CatchupResumePolicy.decide(start, end, start + 600_000L))
    }

    @Test
    fun nearTheEnd_clearsEntry() {
        assertEquals(Decision.CLEAR, CatchupResumePolicy.decide(start, end, end - 10_000L))
    }

    @Test
    fun backAtTheStart_clearsStaleEntry() {
        // El usuario vuelve a ver el programa desde el principio: la posición vieja ya no vale.
        assertEquals(Decision.CLEAR, CatchupResumePolicy.decide(start, end, start + 5_000L))
    }

    @Test
    fun beforeProgramStart_isIgnored() {
        // Instante anterior al programa: dato basura de una transición, no se toca nada.
        assertEquals(Decision.IGNORE, CatchupResumePolicy.decide(start, end, start - 60_000L))
    }

    @Test
    fun pastTheEnd_countsAsWatched() {
        assertEquals(Decision.CLEAR, CatchupResumePolicy.decide(start, end, end + 60_000L))
    }

    @Test
    fun unknownEnd_stillSavesMiddle() {
        assertEquals(Decision.SAVE, CatchupResumePolicy.decide(start, 0L, start + 600_000L))
    }
}

package com.trama.trama.ui.content

import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.ui.content.model.RowPillStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Cada estado de grabación tiene su propio estilo de pastilla (color + texto, nunca solo color). */
class RecordingPillStyleTest {

    @Test
    fun `cada estado tiene su estilo`() {
        assertEquals(RowPillStyle.RECORDING, RecordingDisplayMapper.pillStyleFor(RecordingJobStatus.RECORDING))
        assertEquals(RowPillStyle.PENDING, RecordingDisplayMapper.pillStyleFor(RecordingJobStatus.SCHEDULED))
        assertEquals(RowPillStyle.COMPLETED, RecordingDisplayMapper.pillStyleFor(RecordingJobStatus.COMPLETED))
        assertEquals(RowPillStyle.NEUTRAL, RecordingDisplayMapper.pillStyleFor(RecordingJobStatus.CANCELLED))
        assertEquals(RowPillStyle.FAILED, RecordingDisplayMapper.pillStyleFor(RecordingJobStatus.FAILED))
    }

    @Test
    fun `los tres estados principales no comparten estilo`() {
        val styles = listOf(
            RecordingJobStatus.RECORDING, RecordingJobStatus.SCHEDULED, RecordingJobStatus.COMPLETED
        ).map(RecordingDisplayMapper::pillStyleFor)
        assertEquals(3, styles.toSet().size)
        assertNotEquals(RowPillStyle.DATE, styles[0])
    }
}

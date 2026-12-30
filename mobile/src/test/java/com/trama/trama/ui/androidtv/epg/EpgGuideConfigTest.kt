package com.trama.trama.ui.androidtv.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EpgGuideConfigTest {

    @Test
    fun `valores iniciales son los del look actual y la escala es un parámetro`() {
        val config = EpgGuideConfig()
        assertEquals(300, config.pixelsPerHour)
        assertEquals(36, config.rowHeightPx)
        assertEquals(160, config.channelColumnWidthPx)
        assertEquals(30L * 60_000L, config.timelineLabelUnitMs)
        assertEquals(300, config.timeScale.pixelsPerHour)

        val zoomed = config.copy(pixelsPerHour = 450)
        assertEquals(450, zoomed.timeScale.pixelsPerHour)
    }

    @Test
    fun `rechaza valores imposibles`() {
        assertThrows(IllegalArgumentException::class.java) { EpgGuideConfig(pixelsPerHour = 0) }
        assertThrows(IllegalArgumentException::class.java) { EpgGuideConfig(rowHeightPx = 0) }
        assertThrows(IllegalArgumentException::class.java) { EpgGuideConfig(timelineLabelUnitMs = 0) }
    }
}

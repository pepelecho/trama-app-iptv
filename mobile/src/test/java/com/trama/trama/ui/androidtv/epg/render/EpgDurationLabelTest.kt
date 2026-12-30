package com.trama.trama.ui.androidtv.epg.render

import org.junit.Assert.assertEquals
import org.junit.Test

/** Duración corta ("1h 50m") igual en el encabezado de la guía y en las celdas de programa. */
class EpgDurationLabelTest {

    @Test
    fun `horas y minutos`() {
        assertEquals("1h 50m", EpgDurationLabel.short(110))
        assertEquals("2h 24m", EpgDurationLabel.short(144))
    }

    @Test
    fun `horas exactas sin minutos`() {
        assertEquals("1h", EpgDurationLabel.short(60))
        assertEquals("3h", EpgDurationLabel.short(180))
    }

    @Test
    fun `menos de una hora solo minutos`() {
        assertEquals("45m", EpgDurationLabel.short(45))
        assertEquals("1m", EpgDurationLabel.short(1))
    }

    @Test
    fun `cero y negativos se quedan en 0m`() {
        assertEquals("0m", EpgDurationLabel.short(0))
        assertEquals("0m", EpgDurationLabel.short(-5))
    }
}

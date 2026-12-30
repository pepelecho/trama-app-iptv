package com.trama.trama.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** La duración leída del archivo (ffmpeg) no es fiable si el TS trae un salto de reloj (p. ej. +24 h). */
class RecordingDurationSanityTest {

    @Test
    fun `duracion de archivo coherente con el reloj se acepta`() {
        assertEquals(55, RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 55, wallClockMinutes = 56))
    }

    @Test
    fun `salto de 24 horas en una grabacion de 4 minutos se descarta`() {
        assertNull(RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 1444, wallClockMinutes = 4))
    }

    @Test
    fun `grabacion corta con margen pequeno se acepta`() {
        assertEquals(3, RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 3, wallClockMinutes = 1))
    }

    @Test
    fun `sin reloj de referencia se acepta si no es absurda`() {
        assertEquals(90, RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 90, wallClockMinutes = null))
    }

    @Test
    fun `sin reloj de referencia una duracion de mas de 12 horas se descarta`() {
        assertNull(RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 1444, wallClockMinutes = null))
    }

    @Test
    fun `duracion cero o negativa se descarta`() {
        assertNull(RecordingDurationSanity.plausibleFileMinutes(fileMinutes = 0, wallClockMinutes = 10))
    }

    @Test
    fun `minutos de reloj entre dos instantes`() {
        assertEquals(4, RecordingDurationSanity.wallClockMinutes(startMs = 0L, endMs = 4 * 60_000L + 20_000L))
        assertNull(RecordingDurationSanity.wallClockMinutes(startMs = 10L, endMs = 5L))
    }
}

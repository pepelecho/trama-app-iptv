package com.trama.trama.data.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reestructuración de la guía, Etapa 1: reglas de aceptación de una ingesta. Test JVM puro. */
class EpgIngestValidatorTest {

    private fun stats(
        channels: Int = 10,
        programmes: Int = 1_000,
        channelsWithProgrammes: Int = 10,
        earliest: Long? = 1_000L,
        latest: Long? = 2_000L,
        previous: Int = 0
    ) = EpgIngestStats(channels, programmes, channelsWithProgrammes, earliest, latest, previous)

    @Test
    fun `documento normal se acepta sin avisos`() {
        assertEquals(EpgIngestValidator.Verdict.Accept(), EpgIngestValidator.validate(stats()))
    }

    @Test
    fun `sin programas se rechaza`() {
        val verdict = EpgIngestValidator.validate(stats(programmes = 0, channelsWithProgrammes = 0, earliest = null, latest = null))
        assertTrue(verdict is EpgIngestValidator.Verdict.Reject)
    }

    @Test
    fun `sin canales se rechaza`() {
        assertTrue(EpgIngestValidator.validate(stats(channels = 0)) is EpgIngestValidator.Verdict.Reject)
    }

    @Test
    fun `rango temporal incoherente se rechaza`() {
        assertTrue(EpgIngestValidator.validate(stats(earliest = 2_000L, latest = 2_000L)) is EpgIngestValidator.Verdict.Reject)
        assertTrue(EpgIngestValidator.validate(stats(earliest = null)) is EpgIngestValidator.Verdict.Reject)
        assertTrue(EpgIngestValidator.validate(stats(latest = null)) is EpgIngestValidator.Verdict.Reject)
    }

    @Test
    fun `feed anormalmente reducido se acepta con aviso solo si el anterior era significativo`() {
        val shrunk = EpgIngestValidator.validate(stats(programmes = 50, previous = 1_000))
        assertTrue(shrunk is EpgIngestValidator.Verdict.Accept)
        assertEquals(1, (shrunk as EpgIngestValidator.Verdict.Accept).warnings.size)

        val smallPrevious = EpgIngestValidator.validate(stats(programmes = 5, previous = 100))
        assertEquals(EpgIngestValidator.Verdict.Accept(), smallPrevious)

        val custom = EpgIngestConfig(shrinkWarnRatio = 0.5, shrinkWarnMinPrevious = 100)
        val customVerdict = EpgIngestValidator.validate(stats(programmes = 40, previous = 100), custom)
        assertEquals(1, (customVerdict as EpgIngestValidator.Verdict.Accept).warnings.size)
    }
}

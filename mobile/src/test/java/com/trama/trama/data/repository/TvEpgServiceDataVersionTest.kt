package com.trama.trama.data.repository

import com.trama.trama.data.epg.EpgDataVersion
import com.trama.trama.data.epg.EpgIngestPipeline.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reestructuración de la guía, Etapa 1: `EpgDataVersion` solo avanza tras una promoción real.
 * Test JVM puro sobre la regla que aplica [TvEpgService] y sobre el contador.
 */
class TvEpgServiceDataVersionTest {

    private val nonPromoting = listOf(
        Result.NotModified,
        Result.NotDue,
        Result.AlreadyFresh,
        Result.Skipped("deshabilitada"),
        Result.Rejected("vacío"),
        Result.Discarded("obsoleta"),
        Result.Failed("red", retryable = true)
    )

    @Test
    fun `ningún resultado que no sea Promoted publica versión`() {
        nonPromoting.forEach { result ->
            assertFalse("$result no debe publicar", TvEpgService.shouldPublishDataVersion(listOf(result)))
        }
        assertFalse(TvEpgService.shouldPublishDataVersion(nonPromoting))
        assertFalse(TvEpgService.shouldPublishDataVersion(emptyList()))
    }

    @Test
    fun `una promoción real entre varias fuentes publica versión`() {
        val results = nonPromoting + Result.Promoted(programmes = 10, channels = 2, replacedActive = 1, warnings = emptyList())
        assertTrue(TvEpgService.shouldPublishDataVersion(results))
    }

    @Test
    fun `el contador es monótono y expone el valor actual`() {
        val version = EpgDataVersion()
        assertEquals(0L, version.current())
        assertEquals(1L, version.bump())
        assertEquals(2L, version.bump())
        assertEquals(2L, version.version.value)
    }

    @Test
    fun `contador de éxito del refresco manual`() {
        assertTrue(TvEpgService.countsAsSuccess(Result.Promoted(1, 1, 0, emptyList())))
        assertTrue(TvEpgService.countsAsSuccess(Result.NotModified))
        assertTrue(TvEpgService.countsAsSuccess(Result.AlreadyFresh))
        assertTrue(TvEpgService.countsAsSuccess(Result.Discarded("obsoleta")))
        assertFalse(TvEpgService.countsAsSuccess(Result.Rejected("vacío")))
        assertFalse(TvEpgService.countsAsSuccess(Result.Failed("red", true)))
        assertFalse(TvEpgService.countsAsSuccess(Result.Skipped("sin URL")))
        assertFalse(TvEpgService.countsAsSuccess(Result.NotDue))
    }
}

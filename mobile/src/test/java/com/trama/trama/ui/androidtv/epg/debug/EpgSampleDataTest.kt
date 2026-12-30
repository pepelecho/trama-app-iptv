package com.trama.trama.ui.androidtv.epg.debug

import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgSampleDataTest {

    private val data = EpgSampleData.generate(NOW_MS, channelCount = 80)

    @Test
    fun `es determinista, tiene 50 o mas canales y cobertura de varios dias`() {
        val again = EpgSampleData.generate(NOW_MS, channelCount = 80)
        assertEquals(80, data.rowCount)
        assertTrue(data.rowCount >= 50)
        assertEquals(NOW_MS - 24 * HOUR, data.coverage.startMs)
        assertEquals(NOW_MS + 48 * HOUR, data.coverage.endMs)
        for (i in 0 until data.rowCount) {
            assertEquals(data.channelAt(i), again.channelAt(i))
            assertEquals(data.programsAt(i), again.programsAt(i))
        }
        val other = EpgSampleData.generate(NOW_MS, channelCount = 80, seed = 7)
        assertTrue("otra semilla cambia los patrones aleatorios", (0 until 80).any { data.programsAt(it) != other.programsAt(it) })
    }

    @Test
    fun `cada fila esta ordenada por inicio y dentro de la cobertura, y hay varios programas por canal`() {
        for (i in 0 until data.rowCount) {
            val list = data.programsAt(i)
            assertTrue("fila $i con pocos programas", list.size >= 5)
            assertTrue(list.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
            assertTrue(list.all { it.startMs >= data.coverage.startMs && it.endMs <= data.coverage.endMs })
            assertTrue(list.all { it.endMs > it.startMs })
        }
    }

    @Test
    fun `cubre duraciones distintas, consecutivos, huecos, solapados, largos y dispersos`() {
        val durations = (0 until data.rowCount).flatMap { data.programsAt(it) }.map { it.range.durationMs }.toSet()
        assertTrue("duraciones distintas", durations.size >= 6)
        val consecutive = data.programsAt(0)
        assertTrue(consecutive.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        val gaps = data.programsAt(3)
        assertTrue("huecos explícitos", gaps.any { it.isGap })
        assertTrue("huecos implícitos", gaps.filterNot { it.isGap }.zipWithNext().any { (a, b) -> b.startMs > a.endMs })
        val overlapped = data.programsAt(4)
        assertTrue("solapados", overlapped.zipWithNext().any { (a, b) -> b.startMs < a.endMs })
        assertTrue("maratón de 30 h", data.programsAt(5).any { it.range.durationMs == 30 * HOUR })
        val sparse = data.programsAt(6)
        assertTrue("dispersos", sparse.zipWithNext().all { (a, b) -> b.startMs - a.endMs >= 4 * HOUR })
    }
}

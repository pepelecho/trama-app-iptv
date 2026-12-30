package com.trama.trama.player.iptv.mkv

import androidx.media3.common.C
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TRAMA: mapa de búsqueda estimado por tasa de bits para MKV sin índice fiable. */
class ResilientSeekMapTest {

    // 100 s de vídeo en 1.000.000 bytes de clústeres que empiezan en el byte 1.000.
    private val durationUs = 100_000_000L
    private val estimator = ResilientSeekMap.Estimator(durationUs, 1_000L, 1_001_000L)

    @Test
    fun `posicion estimada -- interpolacion lineal acotada al tramo de datos`() {
        assertEquals(1_000L, estimator.positionForTimeUs(0L))
        assertEquals(501_000L, estimator.positionForTimeUs(50_000_000L))
        assertEquals(1_000_999L, estimator.positionForTimeUs(durationUs)) // nunca el byte final
        assertEquals(1_000L, estimator.positionForTimeUs(-5L))
        assertEquals(1_000_999L, estimator.positionForTimeUs(durationUs * 2))
    }

    @Test
    fun `refinamiento -- desde un cluster conocido con la tasa de bits media`() {
        // Clúster conocido en el byte 400.000 con tiempo 30 s; objetivo 50 s -> +20 s * 10.000 B/s.
        assertEquals(600_000L, estimator.refine(400_000L, 30_000_000L, 50_000_000L))
        // Hacia atrás y acotado al inicio de los datos.
        assertEquals(1_000L, estimator.refine(50_000L, 30_000_000L, 0L))
    }

    @Test
    fun `sin cues -- todo se estima y toda posicion es estimada`() {
        val map = ResilientSeekMap(null, null, C.TIME_UNSET, estimator)
        assertTrue(map.isSeekable)
        assertEquals(durationUs, map.durationUs)
        val points = map.getSeekPoints(25_000_000L)
        assertEquals(25_000_000L, points.first.timeUs)
        assertEquals(251_000L, points.first.position)
        assertTrue(map.isEstimatedPosition(251_000L))
        assertFalse(map.hasPartialCues())
    }

    @Test
    fun `cues parciales -- cues hasta donde llegan, estimacion despues`() {
        val cueMap: SeekMap = object : SeekMap {
            override fun isSeekable(): Boolean = true
            override fun getDurationUs(): Long = durationUs
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints =
                SeekMap.SeekPoints(SeekPoint(timeUs, 777L))
        }
        val map = ResilientSeekMap(cueMap, longArrayOf(5_000L, 777L), /* lastCueTimeUs= */ 40_000_000L, estimator)

        // Dentro de la cobertura de los Cues: responde el mapa de Cues.
        assertEquals(777L, map.getSeekPoints(10_000_000L).first.position)
        assertFalse(map.isEstimatedPosition(777L))
        assertFalse(map.isEstimatedPosition(5_000L))
        // Fuera: estimación.
        assertEquals(801_000L, map.getSeekPoints(80_000_000L).first.position)
        assertTrue(map.isEstimatedPosition(801_000L))
        assertTrue(map.hasPartialCues())
    }

    @Test
    fun `estimator no utilizable sin duracion o sin tramo de datos`() {
        assertFalse(ResilientSeekMap.Estimator.isUsable(C.TIME_UNSET, 0L, 100L))
        assertFalse(ResilientSeekMap.Estimator.isUsable(10L, 100L, 100L))
        assertFalse(ResilientSeekMap.Estimator.isUsable(10L, C.INDEX_UNSET.toLong(), 100L))
        assertTrue(ResilientSeekMap.Estimator.isUsable(10L, 0L, 100L))
    }
}

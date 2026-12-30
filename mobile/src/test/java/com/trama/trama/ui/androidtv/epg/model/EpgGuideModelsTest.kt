package com.trama.trama.ui.androidtv.epg.model

import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgGuideModelsTest {

    @Test
    fun `EpgTimeRange es semiabierto y detecta solapes`() {
        val r = EpgTimeRange(NOW_MS, NOW_MS + HOUR)
        assertEquals(HOUR, r.durationMs)
        assertTrue(r.contains(NOW_MS))
        assertTrue(r.contains(NOW_MS + HOUR - 1))
        assertFalse(r.contains(NOW_MS + HOUR))
        assertTrue(r.overlaps(EpgTimeRange(NOW_MS + HOUR - 1, NOW_MS + 2 * HOUR)))
        assertFalse("contiguos no solapan", r.overlaps(EpgTimeRange(NOW_MS + HOUR, NOW_MS + 2 * HOUR)))
        assertTrue(r.overlaps(NOW_MS - HOUR, NOW_MS + 1))
        assertThrows(IllegalArgumentException::class.java) { EpgTimeRange(NOW_MS, NOW_MS - 1) }
        assertEquals(0L, EpgTimeRange(NOW_MS, NOW_MS).durationMs)
    }

    @Test
    fun `EpgViewport separa scroll horizontal y vertical`() {
        val vp = EpgViewport(scrollXPx = 100, scrollYPx = 50, widthPx = 1_400, heightPx = 580)
        assertEquals(1_500, vp.rightPx)
        assertEquals(630, vp.bottomPx)
        val h = vp.scrolledHorizontally(300)
        assertEquals(400, h.scrollXPx)
        assertEquals(50, h.scrollYPx)
        val v = vp.scrolledVertically(-36)
        assertEquals(100, v.scrollXPx)
        assertEquals(14, v.scrollYPx)
        assertThrows(IllegalArgumentException::class.java) { EpgViewport(0, 0, 0, 10) }
    }

    @Test
    fun `EpgXSpan y EpgRowSpan exponen sus bordes`() {
        val span = EpgXSpan(xPx = -50, widthPx = 120)
        assertEquals(70, span.endPx)
        assertTrue(span.overlapsPx(0, 1_400))
        assertFalse(span.overlapsPx(70, 1_400))
        val row = EpgRowSpan(index = 3, topPx = 108, heightPx = 36)
        assertEquals(144, row.bottomPx)
    }

    @Test
    fun `EpgProgramItem expone inicio y fin de su intervalo`() {
        val p = EpgProgramItem(1L, "c1", EpgTimeRange(NOW_MS, NOW_MS + HOUR), "t")
        assertEquals(NOW_MS, p.startMs)
        assertEquals(NOW_MS + HOUR, p.endMs)
        assertFalse(p.isGap)
    }
}

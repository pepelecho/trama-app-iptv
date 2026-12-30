package com.trama.trama.ui.androidtv.epg.geometry

import com.trama.trama.ui.androidtv.epg.EpgTestSupport.DAY
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgTimeScaleTest {

    private val scale = EpgTimeScale(300)

    @Test
    fun `una hora son exactamente pixelsPerHour y 30 minutos la mitad`() {
        assertEquals(300, scale.pxFromDuration(HOUR))
        assertEquals(150, scale.pxFromDuration(30 * MINUTE))
        assertEquals(scale.pxFromDuration(HOUR) / 2, scale.pxFromDuration(30 * MINUTE))
        assertEquals(0, scale.pxFromDuration(0))
    }

    @Test
    fun `es monótona y sin saltos arbitrarios minuto a minuto, también con escalas no divisibles`() {
        for (pph in listOf(300, 301, 137, 1000, 17)) {
            val s = EpgTimeScale(pph)
            val maxStep = (pph + 59) / 60 // ceil(px/h ÷ 60)
            var previous = s.pxFromDuration(-3 * HOUR)
            var t = -3 * HOUR + MINUTE
            while (t <= 3 * HOUR) {
                val px = s.pxFromDuration(t)
                assertTrue("no monótona en $pph px/h en t=$t", px >= previous)
                assertTrue("salto de ${px - previous} px en $pph px/h", px - previous <= maxStep)
                previous = px
                t += MINUTE
            }
            assertEquals("una hora exacta", pph, s.pxFromDuration(HOUR) - s.pxFromDuration(0))
            assertEquals("una hora exacta antes del origen", pph, s.pxFromDuration(0) - s.pxFromDuration(-HOUR))
        }
    }

    @Test
    fun `los negativos son simétricos gracias a floorDiv`() {
        assertEquals(-300, scale.pxFromDuration(-HOUR))
        assertEquals(-150, scale.pxFromDuration(-30 * MINUTE))
        // 1 ms antes del origen cae en el píxel -1 (no en 0): sin "escalón" plano alrededor del origen.
        assertEquals(-1, scale.pxFromDuration(-1))
    }

    @Test
    fun `duraciones muy largas no desbordan`() {
        val tenYears = 3_650 * DAY
        assertEquals(3_650L * 24 * 300, scale.pxFromDuration(tenYears).toLong())
        assertEquals(tenYears, scale.durationFromPx(scale.pxFromDuration(tenYears)))
    }

    @Test
    fun `durationFromPx invierte pxFromDuration en múltiplos exactos`() {
        assertEquals(HOUR, scale.durationFromPx(300))
        assertEquals(-HOUR, scale.durationFromPx(-300))
        assertEquals(12 * MINUTE, scale.durationFromPx(60))
        // Ida y vuelta: nunca se pierde más de un píxel.
        for (px in -1000..1000 step 7) {
            val back = scale.pxFromDuration(scale.durationFromPx(px))
            assertTrue("px=$px back=$back", back == px || back == px - 1)
        }
    }
}

package com.trama.trama.ui.androidtv.epg.geometry

import com.trama.trama.ui.androidtv.epg.EpgTestSupport.DAY
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MADRID
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.ORIGIN_MS
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.hourly
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.program
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Guía EPG canvas, Fase 0. Principio bajo prueba: `x = (start − origen) · px/ms`,
 * `width = (end − start) · px/ms`. Nada depende del programa anterior ni del viewport.
 */
class EpgGeometryTest {

    private val scale = EpgTimeScale(300)
    private val geometry = EpgGeometry(originMs = ORIGIN_MS, scale = scale, rowHeightPx = 36)
    private val viewport = EpgViewport(scrollXPx = 0, scrollYPx = 0, widthPx = 1_400, heightPx = 580)

    // ------------------------------------------------------------------ eje temporal

    @Test
    fun `mismo instante, misma x, en cualquier canal y con cualquier otro programa alrededor`() {
        val t = ORIGIN_MS + 5 * HOUR + 17 * MINUTE
        val a = program(t, t + HOUR, channelId = "c1")
        val b = program(t, t + 2 * HOUR, channelId = "c2")
        val c = program(t, t + 10 * MINUTE, channelId = "c3")
        assertEquals(geometry.xFromTime(t), geometry.spanOf(a).xPx)
        assertEquals(geometry.spanOf(a).xPx, geometry.spanOf(b).xPx)
        assertEquals(geometry.spanOf(a).xPx, geometry.spanOf(c).xPx)
    }

    @Test
    fun `aumentar la hora aumenta x`() {
        var previous = geometry.xFromTime(ORIGIN_MS - DAY)
        var t = ORIGIN_MS - DAY + MINUTE
        while (t <= ORIGIN_MS + 2 * DAY) {
            val x = geometry.xFromTime(t)
            assertTrue("t=$t", x >= previous)
            previous = x
            t += MINUTE
        }
        assertTrue(geometry.xFromTime(ORIGIN_MS + HOUR) > geometry.xFromTime(ORIGIN_MS))
        assertEquals(300, geometry.xFromTime(ORIGIN_MS + HOUR) - geometry.xFromTime(ORIGIN_MS))
    }

    @Test
    fun `cambiar de canal no cambia x ni la anchura`() {
        val start = ORIGIN_MS + 20 * HOUR
        val spans = listOf("c1", "c2", "c999").map { geometry.spanOf(program(start, start + 45 * MINUTE, channelId = it)) }
        assertEquals(1, spans.toSet().size)
        assertEquals(225, spans.first().widthPx)
    }

    @Test
    fun `cambiar el viewport no cambia la geometría absoluta, solo la posición relativa`() {
        val p = program(ORIGIN_MS + 3 * HOUR, ORIGIN_MS + 4 * HOUR)
        val absolute = geometry.spanOf(p)
        val moved = viewport.scrolledHorizontally(700).scrolledVertically(360)
        assertEquals(absolute, geometry.spanOf(p))
        val relativeBefore = geometry.spanInViewport(p, viewport)
        val relativeAfter = geometry.spanInViewport(p, moved)
        assertEquals(absolute.widthPx, relativeBefore.widthPx)
        assertEquals(absolute.widthPx, relativeAfter.widthPx)
        assertEquals(relativeBefore.xPx - 700, relativeAfter.xPx)
        // El scroll vertical no toca la horizontal.
        assertEquals(relativeBefore.xPx, geometry.spanInViewport(p, viewport.scrolledVertically(1_000)).xPx)
    }

    @Test
    fun `un programa de 30 minutos ocupa exactamente la mitad que uno de 60`() {
        val t = ORIGIN_MS + 9 * HOUR
        val half = geometry.spanOf(program(t, t + 30 * MINUTE)).widthPx
        val full = geometry.spanOf(program(t, t + HOUR)).widthPx
        assertEquals(300, full)
        assertEquals(150, half)
        assertEquals(full, 2 * half)
        // También con una escala que no divide exacto: la anchura solo depende de la duración.
        val odd = geometry.copyWith(EpgTimeScale(301))
        assertEquals(odd.scale.pxFromDuration(30 * MINUTE), odd.spanOf(program(t, t + 30 * MINUTE)).widthPx)
    }

    @Test
    fun `programas solapados se calculan cada uno por su propio intervalo`() {
        val t = ORIGIN_MS + 6 * HOUR
        val a = program(t, t + 2 * HOUR)
        val b = program(t + 30 * MINUTE, t + HOUR)          // dentro de a
        val c = program(t + 90 * MINUTE, t + 3 * HOUR)      // cruza el fin de a
        val sa = geometry.spanOf(a)
        val sb = geometry.spanOf(b)
        val sc = geometry.spanOf(c)
        assertEquals(EpgXSpanExpect(1_800, 600), sa.expect())
        assertEquals(EpgXSpanExpect(1_950, 150), sb.expect())
        assertEquals(EpgXSpanExpect(2_250, 450), sc.expect())
        // Y aparecen todos como visibles en un viewport que los cubre; el orden es el de inicio.
        val visible = geometry.visiblePrograms(listOf(a, b, c), EpgTimeRange(t, t + 3 * HOUR))
        assertEquals(listOf(a, b, c), visible)
    }

    @Test
    fun `los cambios de día son continuos, incluidos los días de 23 y 25 horas`() {
        // Medianoche de Madrid: el programa que cruza el día tiene la anchura de su duración real.
        val late = program(madrid(2026, 9, 10, 23, 30), madrid(2026, 9, 11, 0, 30))
        assertEquals(300, geometry.spanOf(late).widthPx)
        assertEquals(geometry.xFromTime(madrid(2026, 9, 11, 0, 0)), geometry.spanOf(late).xPx + 150)

        // Cambio a horario de verano (2026-03-29, día de 23 h) y a invierno (2026-10-25, 25 h):
        // un "día" mide lo que dura de verdad, sin saltos ni huecos en el eje.
        val springOrigin = geometry.withOrigin(madrid(2026, 3, 29, 0, 0))
        assertEquals(23 * 300, springOrigin.xFromTime(madrid(2026, 3, 30, 0, 0)))
        val autumnOrigin = geometry.withOrigin(madrid(2026, 10, 25, 0, 0))
        assertEquals(25 * 300, autumnOrigin.xFromTime(madrid(2026, 10, 26, 0, 0)))

        // Alrededor del salto de hora la escala sigue siendo minuto a minuto.
        val jump = madrid(2026, 3, 29, 1, 59)
        assertEquals(5, springOrigin.xFromTime(jump + MINUTE) - springOrigin.xFromTime(jump))
        assertEquals("03:00", Instant.ofEpochMilli(jump + MINUTE).atZone(MADRID).toLocalTime().toString())
    }

    @Test
    fun `el origen puede desplazarse sin destruir la geometría`() {
        val p = program(ORIGIN_MS + 8 * HOUR, ORIGIN_MS + 9 * HOUR + 15 * MINUTE)
        val q = program(ORIGIN_MS + 30 * HOUR, ORIGIN_MS + 31 * HOUR)
        val shifted = geometry.withOrigin(ORIGIN_MS - 3 * DAY + 7 * MINUTE)
        val shift = geometry.originShiftPxTo(shifted)

        // Anchuras y distancias iguales; x absolutas desplazadas todas la misma cantidad.
        assertEquals(geometry.spanOf(p).widthPx, shifted.spanOf(p).widthPx)
        assertEquals(geometry.spanOf(q).xPx - geometry.spanOf(p).xPx, shifted.spanOf(q).xPx - shifted.spanOf(p).xPx)
        assertEquals(geometry.spanOf(p).xPx + shift, shifted.spanOf(p).xPx)

        // El viewport reubicado muestra exactamente lo mismo.
        val vp = viewport.scrolledHorizontally(geometry.xFromTime(ORIGIN_MS + 7 * HOUR))
        val rebased = geometry.rebaseViewport(vp, shifted)
        assertEquals(geometry.spanInViewport(p, vp), shifted.spanInViewport(p, rebased))
        assertEquals(geometry.timeRangeOf(vp), shifted.timeRangeOf(rebased))
    }

    @Test
    fun `no hay saltos arbitrarios, xFromTime y timeFromX son coherentes`() {
        for (t in listOf(ORIGIN_MS - 5 * DAY, ORIGIN_MS - 1, ORIGIN_MS, ORIGIN_MS + 1, ORIGIN_MS + 13 * HOUR + 1234, ORIGIN_MS + 6 * DAY)) {
            val x = geometry.xFromTime(t)
            val back = geometry.timeFromX(x)
            assertTrue("t=$t x=$x back=$back", back <= t && t - back < scale.durationFromPx(1) + 1)
            assertEquals(x, geometry.xFromTime(back))
        }
        val vpStart = geometry.viewportStartingAt(ORIGIN_MS + 10 * HOUR, viewport)
        assertEquals(ORIGIN_MS + 10 * HOUR, geometry.timeRangeOf(vpStart).startMs)
        assertEquals(scale.durationFromPx(1_400), geometry.timeRangeOf(vpStart).durationMs)
    }

    // ------------------------------------------------------------------ filas

    @Test
    fun `las filas dependen solo del índice y del alto de fila`() {
        assertEquals(0, geometry.rowTop(0))
        assertEquals(36 * 7, geometry.rowTop(7))
        assertEquals(7, geometry.rowIndexAt(36 * 7))
        assertEquals(7, geometry.rowIndexAt(36 * 8 - 1))
        assertEquals(-1, geometry.rowIndexAt(-1))
        assertEquals(0..16, geometry.visibleRows(viewport, rowCount = 100))          // 580 / 36 = 16,1 → filas 0..16
        assertEquals(10..26, geometry.visibleRows(viewport.scrolledVertically(360), rowCount = 100))
        assertEquals(95..99, geometry.visibleRows(viewport.scrolledVertically(36 * 95), rowCount = 100))
        assertEquals(IntRange.EMPTY, geometry.visibleRows(viewport, rowCount = 0))
        // El scroll horizontal no altera las filas visibles.
        assertEquals(geometry.visibleRows(viewport, 100), geometry.visibleRows(viewport.scrolledHorizontally(9_999), 100))
    }

    // ------------------------------------------------------------------ programas visibles

    @Test
    fun `visiblePrograms devuelve solo los que solapan el intervalo, con búsqueda binaria`() {
        val programs = hourly(ORIGIN_MS - 2 * DAY, 24 * 5) // 5 días, 120 programas de una hora
        val visible = geometry.visiblePrograms(programs, EpgTimeRange(ORIGIN_MS + 10 * HOUR + 30 * MINUTE, ORIGIN_MS + 13 * HOUR))
        assertEquals(listOf("h58", "h59", "h60"), visible.map { it.title })
        assertTrue(geometry.visiblePrograms(emptyList(), EpgTimeRange(ORIGIN_MS, ORIGIN_MS + HOUR)).isEmpty())
        assertTrue(geometry.visiblePrograms(programs, EpgTimeRange(ORIGIN_MS + 30 * DAY, ORIGIN_MS + 31 * DAY)).isEmpty())
        // Un programa que empezó mucho antes del intervalo pero sigue en emisión también aparece.
        val long = program(ORIGIN_MS - 20 * HOUR, ORIGIN_MS + 20 * HOUR, title = "maratón")
        val mixed = (programs + long).sortedBy { it.startMs }
        assertTrue(geometry.visiblePrograms(mixed, EpgTimeRange(ORIGIN_MS + 11 * HOUR, ORIGIN_MS + 12 * HOUR)).any { it.title == "maratón" })
    }

    @Test
    fun `programAt encuentra el programa que contiene el instante y null en los huecos`() {
        val a = program(ORIGIN_MS, ORIGIN_MS + HOUR, title = "a")
        val b = program(ORIGIN_MS + 2 * HOUR, ORIGIN_MS + 3 * HOUR, title = "b")
        val list = listOf(a, b)
        assertSame(a, geometry.programAt(list, ORIGIN_MS))
        assertSame(a, geometry.programAt(list, ORIGIN_MS + HOUR - 1))
        assertNull("hueco entre a y b", geometry.programAt(list, ORIGIN_MS + HOUR))
        assertSame(b, geometry.programAt(list, ORIGIN_MS + 2 * HOUR))
        assertNull(geometry.programAt(list, ORIGIN_MS + 3 * HOUR))
        assertNull(geometry.programAt(emptyList(), ORIGIN_MS))
        // Solapados: el instante dentro de uno largo que empezó antes que otro corto ya acabado.
        val long = program(ORIGIN_MS, ORIGIN_MS + 4 * HOUR, title = "largo")
        val short = program(ORIGIN_MS + HOUR, ORIGIN_MS + 90 * MINUTE, title = "corto")
        assertSame(long, geometry.programAt(listOf(long, short), ORIGIN_MS + 2 * HOUR))
        assertSame(short, geometry.programAt(listOf(long, short), ORIGIN_MS + 70 * MINUTE))
    }

    // ------------------------------------------------------------------ barra de horas

    @Test
    fun `las etiquetas de la barra de horas usan la misma fórmula que las celdas`() {
        val vp = geometry.viewportStartingAt(ORIGIN_MS + 7 * MINUTE, viewport)
        val labels = geometry.timelineLabels(vp, unitMs = 30 * MINUTE, leadUnits = 1)
        assertEquals(ORIGIN_MS - 30 * MINUTE, labels.first().timeMs)
        assertTrue(labels.zipWithNext().all { (a, b) -> b.timeMs - a.timeMs == 30 * MINUTE })
        assertTrue(labels.all { it.widthPx == 150 })
        val label = labels.first { it.timeMs == ORIGIN_MS + 2 * HOUR }
        assertEquals(geometry.spanOf(program(ORIGIN_MS + 2 * HOUR, ORIGIN_MS + 3 * HOUR)).xPx, label.xPx)
        assertTrue("cubre hasta el borde derecho", labels.last().xPx + labels.last().widthPx >= vp.rightPx)
        assertTrue("no se pasa más de un tramo", labels.last().xPx < vp.rightPx)
    }

    // ------------------------------------------------------------------ utilidades

    private data class EpgXSpanExpect(val x: Int, val width: Int)

    private fun com.trama.trama.ui.androidtv.epg.model.EpgXSpan.expect() = EpgXSpanExpect(xPx, widthPx)

    private fun EpgGeometry.copyWith(scale: EpgTimeScale) = EpgGeometry(originMs, scale, rowHeightPx)
}

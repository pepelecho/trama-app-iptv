package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import com.trama.trama.ui.androidtv.epg.debug.EpgSampleData
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgNavigationControllerTest {

    private val config = EpgGuideConfig()
    private val data = EpgSampleData.generate(NOW_MS, channelCount = 80)
    private val geometry = EpgGeometry(data.coverage.startMs, config.timeScale, config.rowHeightPx)
    private val viewport = EpgViewport(0, 0, 1_400, 580)
    private val t1630 = madrid(2026, 9, 10, 16, 30)

    private fun controller(row: Int = 10, instant: Long = t1630) =
        EpgNavigationController(config, geometry, data, viewport, instant, row)

    @Test
    fun `OK devuelve el programa del instante y lo entrega al hook, y en un hueco no inventa nada`() {
        val c = controller()
        val activated = ArrayList<Pair<Int, EpgProgramItem>>()
        c.onProgramActivated = { row, p -> activated += row to p }
        val program = c.activate()
        assertSame(c.selectedProgram, program)
        assertTrue(program!!.range.contains(t1630))
        assertEquals(listOf(10 to program), activated)

        val gaps = data.programsAt(3).zipWithNext().first { (a, b) -> b.startMs > a.endMs } // hueco implícito
        val inGap = controller(row = 3, instant = gaps.first.endMs)
        inGap.onProgramActivated = { _, _ -> error("no debe activarse nada en un hueco") }
        val before = inGap.state
        assertNull(inGap.activate())
        assertNull(inGap.selectedProgram)
        assertEquals(before, inGap.state)
    }

    @Test
    fun `solo avisa al observador cuando el estado cambia`() {
        val c = controller()
        var notifications = 0
        c.onStateChanged = { notifications++ }
        c.move(EpgDirection.DOWN)
        c.move(EpgDirection.UP)
        assertEquals(2, notifications)
        val top = controller(row = 0)
        var topNotifications = 0
        top.onStateChanged = { topNotifications++ }
        assertTrue(top.move(EpgDirection.UP).blocked)
        assertEquals(0, topNotifications)
    }

    @Test
    fun `cambiar el tamano del area conserva fila e instante`() {
        val c = controller()
        c.onViewportSizeChanged(900, 300)
        assertEquals(10, c.selection.rowIndex)
        assertEquals(t1630, c.selection.instantMs)
        assertEquals(900, c.viewport.widthPx)
        assertTrue(geometry.timeRangeOf(c.viewport).contains(t1630))
        assertTrue(geometry.visibleRows(c.viewport, data.rowCount).contains(10))
    }

    @Test
    fun `jumpToInstant cambia solo el instante y revela`() {
        val c = controller()
        c.jumpToInstant(NOW_MS)
        assertEquals(10, c.selection.rowIndex)
        assertEquals(NOW_MS, c.selection.instantMs)
        assertTrue(geometry.timeRangeOf(c.viewport).contains(NOW_MS))
    }
}

package com.trama.trama.ui.androidtv.epg.render

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MADRID
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.debug.EpgSampleData
import com.trama.trama.ui.androidtv.epg.model.EpgChannelItem
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guía EPG canvas, Fase 1: el renderer pinta desde la geometría, solo lo visible, y sus dos ejes
 * de scroll son independientes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpgCanvasViewTest {

    private lateinit var view: EpgCanvasView
    private val config = EpgGuideConfig() // 300 px/h, filas de 36 px, columna de 160 px, barra de 36 px
    private val data = EpgSampleData.generate(NOW_MS, channelCount = 80)
    private val canvas = Canvas(Bitmap.createBitmap(1_920, 1_080, Bitmap.Config.ARGB_8888))

    @Before
    fun setUp() {
        view = EpgCanvasView(ApplicationProvider.getApplicationContext<Application>())
        view.clock = { NOW_MS }
        view.configure(config, MADRID)
        layout(1_560, 616) // área de programas: 1400 × 580 → 4h40 y 16,1 filas
        view.setData(data, scrollToTimeMs = NOW_MS - 30 * MINUTE)
    }

    private fun layout(width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun draw() = view.draw(canvas)

    @Test
    fun `pinta 80 canales sin errores y solo las filas visibles`() {
        draw()
        assertEquals(1, view.stats.frames)
        assertEquals(0, view.stats.firstRow)
        assertEquals(16, view.stats.lastRow)
        assertEquals(17, view.stats.rowsDrawn)
        assertTrue(view.stats.programsDrawn > 17)
        assertEquals(view.visibleRows(), view.stats.firstRow..view.stats.lastRow)
    }

    @Test
    fun `el scroll vertical no cambia el tiempo ni el scroll horizontal`() {
        val timeBefore = view.visibleTimeRange()
        val xBefore = view.viewport.scrollXPx
        val originBefore = view.geometry.originMs
        val nowXBefore = view.nowIndicatorScreenX()
        for (i in 1..40) {
            view.scrollVerticallyBy(config.rowHeightPx)
            assertEquals(timeBefore, view.visibleTimeRange())
            assertEquals(xBefore, view.viewport.scrollXPx)
            assertEquals(originBefore, view.geometry.originMs)
            assertEquals(nowXBefore, view.nowIndicatorScreenX())
        }
        assertEquals(40 * config.rowHeightPx, view.viewport.scrollYPx)
        draw()
        assertEquals(40, view.stats.firstRow)
        // Un programa cualquiera sigue exactamente en la misma x de pantalla.
        val p = data.programsAt(0).first { it.range.contains(NOW_MS) }
        assertEquals(config.channelColumnWidthPx + view.geometry.spanInViewport(p, view.viewport).xPx, view.screenXOf(p.startMs))
    }

    @Test
    fun `el scroll horizontal no cambia la fila ni el scroll vertical`() {
        view.scrollVerticallyBy(10 * config.rowHeightPx)
        val yBefore = view.viewport.scrollYPx
        val rowsBefore = view.visibleRows()
        val timeBefore = view.visibleTimeRange()
        val step = config.timeScale.pxFromDuration(30 * MINUTE)
        for (i in 1..8) {
            view.scrollHorizontallyBy(step)
            assertEquals(yBefore, view.viewport.scrollYPx)
            assertEquals(rowsBefore, view.visibleRows())
        }
        assertEquals(timeBefore.startMs + 4 * HOUR, view.visibleTimeRange().startMs)
        draw()
        assertEquals(10, view.stats.firstRow)
    }

    @Test
    fun `los programas mantienen su posicion temporal, la geometria manda`() {
        val p = data.programsAt(1).first { it.range.contains(NOW_MS + 2 * HOUR) }
        val expected = config.channelColumnWidthPx + view.geometry.xFromTime(p.startMs) - view.viewport.scrollXPx
        assertEquals(expected, view.screenXOf(p.startMs))
        view.scrollHorizontallyBy(-100)
        assertEquals(expected + 100, view.screenXOf(p.startMs))
        view.scrollVerticallyBy(300)
        assertEquals(expected + 100, view.screenXOf(p.startMs))
        // Anchura en pantalla = solo la duración.
        assertEquals(config.timeScale.pxFromDuration(p.range.durationMs), view.screenXOf(p.endMs) - view.screenXOf(p.startMs))
    }

    @Test
    fun `no se dibujan programas fuera del intervalo visible`() {
        draw()
        val visible = view.visibleTimeRange()
        var expected = 0
        for (row in view.visibleRows()) {
            expected += view.geometry.visiblePrograms(data.programsAt(row), visible).size
        }
        assertEquals(expected, view.stats.programsDrawn)
        // Y son muchos menos que el total de las filas visibles.
        val total = view.visibleRows().sumOf { data.programsAt(it).size }
        assertTrue("dibujados=${view.stats.programsDrawn} total=$total", view.stats.programsDrawn < total / 3)
    }

    @Test
    fun `programas largos, huecos y solapados no rompen el renderer`() {
        // Maratón de 30 h en el canal 5 visible desde cualquier punto de su intervalo.
        view.scrollToRow(5)
        view.scrollToTime(NOW_MS - 20 * HOUR)
        draw()
        assertTrue(view.stats.programsDrawn > 0)
        view.scrollToTime(NOW_MS + 4 * HOUR)
        draw()
        assertTrue(view.stats.programsDrawn > 0)
        // Huecos (canal 3) y solapados (canal 4) se recorren enteros.
        view.scrollToRow(3)
        view.scrollToTime(NOW_MS - 2 * HOUR)
        draw()
        val gapsRow = view.geometry.visiblePrograms(data.programsAt(3), view.visibleTimeRange())
        assertTrue(gapsRow.any { it.isGap })
        val overlappedRow = view.geometry.visiblePrograms(data.programsAt(4), view.visibleTimeRange())
        assertTrue(overlappedRow.zipWithNext().any { (a, b) -> b.startMs < a.endMs })
        assertTrue(view.stats.programsDrawn >= gapsRow.size + overlappedRow.size)
    }

    @Test
    fun `el indicador de ahora coincide con la geometria y desaparece fuera del viewport`() {
        val expected = config.channelColumnWidthPx + view.geometry.xFromTime(NOW_MS) - view.viewport.scrollXPx
        assertEquals(expected, view.nowIndicatorScreenX())
        assertEquals(config.channelColumnWidthPx + config.timeScale.pxFromDuration(30 * MINUTE), view.nowIndicatorScreenX())
        view.scrollHorizontallyBy(config.timeScale.pxFromDuration(6 * HOUR))
        assertNull(view.nowIndicatorScreenX())
        view.scrollToTime(NOW_MS - 30 * MINUTE)
        assertNotNull(view.nowIndicatorScreenX())
    }

    @Test
    fun `la barra de horas y las celdas comparten la formula`() {
        draw()
        val labels = view.geometry.timelineLabels(view.viewport, config.timelineLabelUnitMs)
        val label = labels.first { it.timeMs == NOW_MS + HOUR }
        assertEquals(view.screenXOf(NOW_MS + HOUR), config.channelColumnWidthPx + label.xPx - view.viewport.scrollXPx)
        assertEquals("mismo conjunto de tramos que la geometría (un tramo de adelanto)", labels.size, view.stats.labelsDrawn)
    }

    @Test
    fun `el scroll se acota a los datos y cambiar de tamano conserva el instante`() {
        view.scrollHorizontallyBy(-1_000_000)
        assertEquals(data.coverage.startMs, view.visibleTimeRange().startMs)
        view.scrollHorizontallyBy(1_000_000)
        assertEquals(data.coverage.endMs, view.visibleTimeRange().endMs)
        view.scrollVerticallyBy(-1_000_000)
        assertEquals(0, view.viewport.scrollYPx)
        view.scrollVerticallyBy(1_000_000)
        assertEquals(80 * config.rowHeightPx - 580, view.viewport.scrollYPx)

        view.scrollToTime(NOW_MS)
        val left = view.visibleTimeRange().startMs
        layout(1_000, 400)
        assertEquals(left, view.visibleTimeRange().startMs)
        assertEquals(840, view.viewport.widthPx)
    }

    @Test
    fun `sin datos no pinta filas y no falla`() {
        val empty = EpgCanvasView(ApplicationProvider.getApplicationContext<Application>())
        empty.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
        empty.layout(0, 0, 800, 400)
        empty.draw(canvas)
        assertEquals(0, empty.stats.rowsDrawn)
        assertEquals(IntRange.EMPTY, empty.visibleRows())
        val tiny = object : EpgGuideData {
            override val rowCount = 1
            override val timelineOriginMs = NOW_MS
            override val coverage = EpgTimeRange(NOW_MS, NOW_MS + HOUR)
            override fun channelAt(index: Int) = EpgChannelItem("x", "X", null, 0)
            override fun programsAt(index: Int): List<EpgProgramItem> = emptyList()
        }
        empty.setData(tiny, NOW_MS)
        empty.draw(canvas)
        assertEquals(1, empty.stats.rowsDrawn)
        assertEquals(0, empty.stats.programsDrawn)
    }
}

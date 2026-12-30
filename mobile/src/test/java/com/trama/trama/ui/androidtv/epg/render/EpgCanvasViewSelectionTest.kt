package com.trama.trama.ui.androidtv.epg.render

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MADRID
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import com.trama.trama.ui.androidtv.epg.debug.EpgSampleData
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import com.trama.trama.ui.androidtv.epg.navigation.EpgDirection
import com.trama.trama.ui.androidtv.epg.navigation.EpgNavigationController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Guía EPG canvas, Fase 2: el Canvas PINTA la selección del controlador; no la posee ni la altera. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpgCanvasViewSelectionTest {

    private lateinit var view: EpgCanvasView
    private lateinit var controller: EpgNavigationController
    private val config = EpgGuideConfig()
    private val data = EpgSampleData.generate(NOW_MS, channelCount = 80)
    private val canvas = Canvas(Bitmap.createBitmap(1_920, 1_080, Bitmap.Config.ARGB_8888))
    private val t1630 = madrid(2026, 9, 10, 16, 30)

    @Before
    fun setUp() {
        view = EpgCanvasView(ApplicationProvider.getApplicationContext<Application>())
        view.clock = { NOW_MS }
        view.configure(config, MADRID)
        view.measure(View.MeasureSpec.makeMeasureSpec(1_560, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(616, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1_560, 616)
        view.setData(data)
        val geometry = EpgGeometry(data.coverage.startMs, config.timeScale, config.rowHeightPx)
        controller = EpgNavigationController(config, geometry, data, EpgViewport(0, 0, 1_400, 580), t1630, 10)
        controller.onStateChanged = { view.applyState(it) }
        view.applyState(controller.state)
    }

    @Test
    fun `pinta el programa seleccionado del instante y sigue al controlador fila a fila`() {
        view.draw(canvas)
        assertEquals(controller.selectedProgram!!.id, view.stats.selectedProgramId)
        assertFalse(view.stats.selectedGapDrawn)
        repeat(6) { controller.move(if (it % 2 == 0) EpgDirection.UP else EpgDirection.DOWN) }
        view.draw(canvas)
        assertEquals(10, view.selection!!.rowIndex)
        assertEquals(t1630, view.selection!!.instantMs)
        assertEquals(controller.selectedProgram!!.id, view.stats.selectedProgramId)
        assertEquals(controller.viewport, view.viewport)
    }

    @Test
    fun `en un hueco pinta el cursor del hueco y ningun programa seleccionado`() {
        val gap = data.programsAt(3).zipWithNext().first { (a, b) -> b.startMs > a.endMs } // hueco implícito
        val geometry = EpgGeometry(data.coverage.startMs, config.timeScale, config.rowHeightPx)
        val c = EpgNavigationController(config, geometry, data, EpgViewport(0, 0, 1_400, 580), gap.first.endMs, 3)
        view.applyState(c.state)
        view.draw(canvas)
        assertEquals(-1L, view.stats.selectedProgramId)
        assertTrue(view.stats.selectedGapDrawn)
    }

    @Test
    fun `applyState con el mismo estado no cambia nada y el View nunca modifica el estado`() {
        val before = view.viewport to view.selection
        view.applyState(controller.state)
        assertEquals(before, view.viewport to view.selection)
        controller.move(EpgDirection.RIGHT)
        assertEquals(controller.state.viewport, view.viewport)
        assertEquals(controller.state.selection, view.selection)
    }
}

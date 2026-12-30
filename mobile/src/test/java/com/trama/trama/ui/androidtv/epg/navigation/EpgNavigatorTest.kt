package com.trama.trama.ui.androidtv.epg.navigation

import com.trama.trama.ui.androidtv.epg.EpgGuideConfig
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MADRID
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import com.trama.trama.ui.androidtv.epg.debug.EpgSampleData
import com.trama.trama.ui.androidtv.epg.geometry.EpgGeometry
import com.trama.trama.ui.androidtv.epg.model.EpgViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Guía EPG canvas, Fase 2: ↑/↓ cambian de fila sin perder el instante; ←/→ cambian el instante sin
 * perder la fila; el programa se deriva de `(fila, instante)`; el viewport se mueve lo mínimo.
 */
class EpgNavigatorTest {

    private val config = EpgGuideConfig() // 300 px/h, filas 36 px, paso 30 min, margen 15 min
    /** Datos deterministas con origen en NOW (2026-09-10 14:00 Madrid): cobertura NOW−24h .. NOW+48h. */
    private val data = EpgSampleData.generate(NOW_MS, channelCount = 80)
    private val geometry = EpgGeometry(data.coverage.startMs, config.timeScale, config.rowHeightPx)
    private val navigator = EpgNavigator(config, geometry, data)
    private val viewport = EpgViewport(scrollXPx = 0, scrollYPx = 0, widthPx = 1_400, heightPx = 580)

    /** 16:30 de Madrid del día de NOW. */
    private val t1630 = madrid(2026, 9, 10, 16, 30)

    private fun at(row: Int, instant: Long): EpgNavigationState = navigator.initialState(viewport, instant, row)

    private fun EpgNavigationState.after(vararg directions: EpgDirection): EpgNavigationState =
        directions.fold(this) { s, d -> navigator.move(s, d).state }

    // ------------------------------------------------------------------ prueba fundamental

    @Test
    fun `fila 10 a las 16-30, UP DOWN UP DOWN UP DOWN, termina exactamente en fila 10 a las 16-30`() {
        val start = at(10, t1630)
        val end = start.after(
            EpgDirection.UP, EpgDirection.DOWN, EpgDirection.UP, EpgDirection.DOWN, EpgDirection.UP, EpgDirection.DOWN
        )
        assertEquals(10, end.selection.rowIndex)
        assertEquals(t1630, end.selection.instantMs)
        assertEquals("16:30", Instant.ofEpochMilli(end.selection.instantMs).atZone(MADRID).toLocalTime().toString())
        assertEquals(start.viewport.scrollXPx, end.viewport.scrollXPx)
        assertEquals(start, end)
    }

    @Test
    fun `RIGHT RIGHT UP UP DOWN DOWN LEFT LEFT vuelve al mismo instante y a la fila 10`() {
        // ←/→ saltan al programa contiguo (no un paso fijo): para que RIGHT,RIGHT,LEFT,LEFT sea
        // exactamente reversible hace falta arrancar justo en el inicio de un programa real, no en
        // un instante cualquiera dentro de uno.
        val programs = data.programsAt(10)
        val startInstant = programs[2].startMs
        val start = at(10, startInstant)
        val end = start.after(
            EpgDirection.RIGHT, EpgDirection.RIGHT, EpgDirection.UP, EpgDirection.UP,
            EpgDirection.DOWN, EpgDirection.DOWN, EpgDirection.LEFT, EpgDirection.LEFT
        )
        assertEquals(10, end.selection.rowIndex)
        assertEquals(startInstant, end.selection.instantMs)
        assertEquals(start.selection, end.selection)
        assertEquals(start.viewport.scrollYPx, end.viewport.scrollYPx)
    }

    // ------------------------------------------------------------------ vertical

    @Test
    fun `UP y DOWN conservan el instante y no tocan scrollX ni el origen`() {
        val start = at(10, t1630)
        val up = navigator.move(start, EpgDirection.UP)
        assertEquals(9, up.state.selection.rowIndex)
        assertEquals(t1630, up.state.selection.instantMs)
        assertEquals(start.viewport.scrollXPx, up.state.viewport.scrollXPx)
        val down = navigator.move(up.state, EpgDirection.DOWN)
        assertEquals(10, down.state.selection.rowIndex)
        assertEquals(t1630, down.state.selection.instantMs)
        assertEquals(start.viewport.scrollXPx, down.state.viewport.scrollXPx)
        assertEquals(data.coverage.startMs, geometry.originMs) // el origen no lo toca nadie
    }

    @Test
    fun `DOWN con nowMs sigue el directo si la seleccion seguia en directo, pero no si ya se navego con LEFT-RIGHT`() {
        // Fila 0 (patrón "30 min"): programas contiguos sin huecos, NOW_MS cae justo al inicio de uno.
        val start = at(0, NOW_MS)
        val later = NOW_MS + 20 * MINUTE // sigue dentro del mismo programa de 30 min

        val moved = navigator.move(start, EpgDirection.DOWN, nowMs = later)
        assertEquals(1, moved.state.selection.rowIndex)
        assertEquals(later, moved.state.selection.instantMs)
        assertEquals(start.viewport.scrollXPx, moved.state.viewport.scrollXPx)

        // ← / → ya movió el instante a otro programa: DOWN con nowMs no debe tocarlo.
        val movedAway = start.after(EpgDirection.RIGHT)
        val untouched = navigator.move(movedAway, EpgDirection.DOWN, nowMs = later)
        assertEquals(movedAway.selection.instantMs, untouched.state.selection.instantMs)

        // Sin nowMs (valor por defecto), el comportamiento de siempre no cambia.
        val legacy = navigator.move(start, EpgDirection.DOWN)
        assertEquals(NOW_MS, legacy.state.selection.instantMs)
    }

    @Test
    fun `40 pulsaciones abajo y 40 arriba conservan exactamente el instante y scrollX`() {
        var state = at(10, t1630)
        val x = state.viewport.scrollXPx
        repeat(40) { state = navigator.move(state, EpgDirection.DOWN).state; assertEquals(t1630, state.selection.instantMs); assertEquals(x, state.viewport.scrollXPx) }
        assertEquals(50, state.selection.rowIndex)
        repeat(40) { state = navigator.move(state, EpgDirection.UP).state; assertEquals(t1630, state.selection.instantMs); assertEquals(x, state.viewport.scrollXPx) }
        assertEquals(10, state.selection.rowIndex)
    }

    @Test
    fun `cambiar de canal no cambia scrollX aunque el programa bajo el instante cambie`() {
        // Fila 0 (30 min) y fila 5 (maratón de 30 h): programas de duración muy distinta bajo el mismo instante.
        var state = at(0, t1630)
        val x = state.viewport.scrollXPx
        val programsSeen = HashSet<Long>()
        repeat(6) {
            state = navigator.move(state, EpgDirection.DOWN).state
            navigator.programAt(state.selection)?.let { programsSeen += it.id }
            assertEquals(t1630, state.selection.instantMs)
            assertEquals(x, state.viewport.scrollXPx)
        }
        assertTrue("el programa resuelto cambia entre filas", programsSeen.size >= 3)
        assertEquals(6, state.selection.rowIndex)
    }

    @Test
    fun `el scroll vertical solo se mueve lo minimo para revelar la fila`() {
        var state = at(0, t1630)
        assertEquals(0, state.viewport.scrollYPx)
        // 580 px / 36 = 16 filas enteras: hasta la fila 15 no hay scroll.
        repeat(15) { state = navigator.move(state, EpgDirection.DOWN).state }
        assertEquals(15, state.selection.rowIndex)
        assertEquals(0, state.viewport.scrollYPx)
        state = navigator.move(state, EpgDirection.DOWN).state
        assertEquals(16, state.selection.rowIndex)
        assertEquals(17 * 36 - 580, state.viewport.scrollYPx) // justo lo necesario para ver la fila 16 entera
        // Subir una fila que sigue visible: sin scroll.
        val y = state.viewport.scrollYPx
        state = navigator.move(state, EpgDirection.UP).state
        assertEquals(y, state.viewport.scrollYPx)
    }

    // ------------------------------------------------------------------ horizontal

    @Test
    fun `LEFT y RIGHT conservan la fila y scrollY, saltando al programa contiguo de la fila`() {
        // ←/→ ya no dan un paso de tiempo fijo: saltan al inicio del programa (o hueco) siguiente o
        // anterior de ESA fila -- así un programa corto se selecciona en una pulsación y uno largo
        // también, sin saltarse ninguno. Se comprueba contra la lista real de la fila, no contra un
        // paso fijo hardcodeado.
        val programs = data.programsAt(10)
        var state = at(10, programs[0].startMs)
        state = navigator.move(state, EpgDirection.RIGHT).state
        assertEquals(10, state.selection.rowIndex)
        assertEquals(programs[1].startMs, state.selection.instantMs)
        state = navigator.move(state, EpgDirection.LEFT).state
        assertEquals(10, state.selection.rowIndex)
        assertEquals(programs[0].startMs, state.selection.instantMs)
        val y = state.viewport.scrollYPx
        repeat(20) { state = navigator.move(state, EpgDirection.RIGHT).state; assertEquals(10, state.selection.rowIndex); assertEquals(y, state.viewport.scrollYPx) }
        assertEquals(programs[20].startMs, state.selection.instantMs)
        repeat(20) { state = navigator.move(state, EpgDirection.LEFT).state; assertEquals(10, state.selection.rowIndex) }
        assertEquals(programs[0].startMs, state.selection.instantMs)
    }

    @Test
    fun `atravesar un hueco, un programa largo y un canal disperso no salta ni se atasca`() {
        // Fila 3 tiene huecos; fila 5 el maratón de 30 h + bloques de 2 h; fila 6 programas dispersos
        // (pocos, muy espaciados). Cada RIGHT debe caer EXACTAMENTE en el siguiente elemento de la
        // lista real de la fila -- ni se salta ninguno (el bug reportado con programas cortos) ni se
        // queda atascado en uno largo.
        for (row in listOf(3, 5, 6)) {
            val programs = data.programsAt(row)
            assertTrue("fila $row necesita varios programas para la prueba", programs.size >= 6)
            var state = at(row, programs[0].startMs)
            val steps = minOf(5, programs.size - 1)
            repeat(steps) { i ->
                state = navigator.move(state, EpgDirection.RIGHT).state
                assertEquals(
                    "fila $row, paso ${i + 1}: debe caer justo en el siguiente programa/hueco, sin saltarse ninguno",
                    programs[i + 1].startMs, state.selection.instantMs
                )
            }
            assertEquals(row, state.selection.rowIndex)
        }
        // Un instante en hueco no resuelve programa, pero la selección sigue siendo válida.
        // Hueco IMPLÍCITO (sin celda "Sin información"): consecutivos de la lista completa con espacio entre ellos.
        val firstGap = data.programsAt(3).zipWithNext().first { (a, b) -> b.startMs > a.endMs }
        val inGap = at(3, firstGap.first.endMs)
        assertNull(navigator.programAt(inGap.selection))
        assertNotNull(navigator.gapAt(inGap.selection))
        assertEquals(firstGap.first.endMs, navigator.gapAt(inGap.selection)!!.startMs)
        assertEquals(firstGap.second.startMs, navigator.gapAt(inGap.selection)!!.endMs)
    }

    /**
     * La celda seleccionada se ve ENTERA (inicio y fin dentro de la pantalla). Si es más ancha que la
     * pantalla es imposible: entonces su inicio queda anclado tras el margen izquierdo.
     */
    private fun assertCellInView(label: String, state: EpgNavigationState) {
        val cell = navigator.programAt(state.selection)?.range ?: return
        val x0 = geometry.xFromTime(cell.startMs)
        val x1 = geometry.xFromTime(cell.endMs)
        val vp = state.viewport
        val marginPx = config.timeScale.pxFromDuration(config.selectionEdgeMarginMs)
        if (x1 - x0 + marginPx <= vp.widthPx) {
            assertTrue("$label: el inicio del programa debe verse", x0 >= vp.scrollXPx)
            assertTrue("$label: el final del programa debe verse (x1=$x1, borde=${vp.rightPx})", x1 <= vp.rightPx)
        } else {
            assertEquals("$label: programa mas ancho que la pantalla, inicio anclado", x0 - marginPx, vp.scrollXPx)
        }
    }

    @Test
    fun `el viewport no se mueve si el programa de destino ya se ve entero, y si no lo deja entero a la vista`() {
        val programs = data.programsAt(10)
        val startInstant = programs.first { it.startMs >= t1630 }.startMs
        val start = EpgNavigationState(EpgSelection(10, startInstant), navigator.clampViewport(geometry.viewportStartingAt(startInstant - 2 * HOUR, viewport)))
        val x0 = start.viewport.scrollXPx
        // Un paso a un programa que ya se ve entero: sin scroll.
        val one = navigator.move(start, EpgDirection.RIGHT).state
        assertCellInView("primer paso", one)
        assertEquals(x0, one.viewport.scrollXPx)
        // Avanzar: cuando el siguiente quedaría recortado, el scroll lo deja ENTERO a la vista.
        var state = start
        var scrolled = false
        repeat(12) { i ->
            val before = state.viewport.scrollXPx
            state = navigator.move(state, EpgDirection.RIGHT).state
            assertCellInView("derecha $i", state)
            if (state.viewport.scrollXPx != before) scrolled = true
        }
        assertTrue("tras avanzar varios programas el scroll debio moverse", scrolled)
        // Volver hacia la izquierda: el programa seleccionado tambien se ve entero siempre.
        repeat(12) { i ->
            state = navigator.move(state, EpgDirection.LEFT).state
            assertCellInView("izquierda $i", state)
        }
        assertEquals(startInstant, state.selection.instantMs)
    }

    @Test
    fun `RIGHT y LEFT dejan siempre entero el programa seleccionado en canales con huecos, maratones y programas dispersos`() {
        for (row in listOf(3, 5, 6, 10, 20)) {
            val programs = data.programsAt(row)
            var state = at(row, programs[0].startMs)
            val steps = minOf(25, programs.size - 1)
            repeat(steps) { i ->
                state = navigator.move(state, EpgDirection.RIGHT).state
                assertCellInView("fila $row, derecha ${i + 1}", state)
            }
            repeat(steps) { i ->
                state = navigator.move(state, EpgDirection.LEFT).state
                assertCellInView("fila $row, izquierda ${i + 1}", state)
            }
            assertEquals(programs[0].startMs, state.selection.instantMs)
        }
    }

    @Test
    fun `tras un programa larguisimo, el siguiente aparece entero y no solo un trozo en el borde derecho`() {
        val programs = data.programsAt(5)
        val marathon = programs.indexOfFirst { it.endMs - it.startMs > 20 * HOUR }
        assertTrue("la fila 5 tiene un maraton de 30 h", marathon > 0 && marathon < programs.size - 1)
        var state = at(5, programs[marathon - 1].startMs)
        state = navigator.move(state, EpgDirection.RIGHT).state
        assertEquals(programs[marathon].startMs, state.selection.instantMs)
        assertCellInView("maraton", state)
        state = navigator.move(state, EpgDirection.RIGHT).state
        assertEquals(programs[marathon + 1].startMs, state.selection.instantMs)
        assertCellInView("programa tras el maraton", state)
    }

    // ------------------------------------------------------------------ límites

    @Test
    fun `los limites bloquean sin excepciones ni saltos`() {
        val top = at(0, t1630)
        val up = navigator.move(top, EpgDirection.UP)
        assertTrue(up.blocked)
        assertSame(top, up.state)

        val bottom = at(79, t1630)
        val down = navigator.move(bottom, EpgDirection.DOWN)
        assertTrue(down.blocked)
        assertSame(bottom, down.state)

        val first = at(10, data.coverage.startMs)
        val left = navigator.move(first, EpgDirection.LEFT)
        assertTrue(left.blocked)
        assertSame(first, left.state)

        val last = at(10, data.coverage.endMs - 1)
        val right = navigator.move(last, EpgDirection.RIGHT)
        assertTrue(right.blocked)
        assertSame(last, right.state)

        // Cerca del límite: avanza (haya o no un programa reseñable tan pegado al borde) pero nunca
        // se pasa de la cobertura real, y se marca como movido (no bloqueado).
        val near = at(10, data.coverage.endMs - 10 * MINUTE)
        val clipped = navigator.move(near, EpgDirection.RIGHT)
        assertFalse(clipped.blocked)
        assertTrue(clipped.state.selection.instantMs > near.selection.instantMs)
        assertTrue(clipped.state.selection.instantMs <= data.coverage.endMs - 1)
    }

    // ------------------------------------------------------------------ selección → programa

    @Test
    fun `la seleccion resuelve el programa por instante y el instante manda aunque las duraciones difieran`() {
        val s0 = EpgSelection(0, t1630) // 30 min
        val s1 = EpgSelection(1, t1630) // 60 min
        val p0 = navigator.programAt(s0)!!
        val p1 = navigator.programAt(s1)!!
        assertTrue(p0.range.contains(t1630))
        assertTrue(p1.range.contains(t1630))
        assertEquals(30 * MINUTE, p0.range.durationMs)
        assertEquals(HOUR, p1.range.durationMs)
        // El instante 16:59 sigue en el mismo programa de 60 min y en el segundo de 30.
        assertSame(p1, navigator.programAt(EpgSelection(1, t1630 + 29 * MINUTE)))
        assertEquals(p0.endMs, navigator.programAt(EpgSelection(0, t1630 + 29 * MINUTE))!!.endMs)
        assertEquals(p0.endMs, navigator.programAt(EpgSelection(0, t1630 + 30 * MINUTE))!!.startMs)
        // Maratón: cualquier instante del día resuelve el mismo programa.
        val marathon = navigator.programAt(EpgSelection(5, NOW_MS))!!
        assertSame(marathon, navigator.programAt(EpgSelection(5, NOW_MS - 20 * HOUR)))
        assertEquals(30 * HOUR, marathon.range.durationMs)
    }

    @Test
    fun `fuera de rango o sin datos no hay programa ni excepcion`() {
        assertNull(navigator.programAt(EpgSelection(-1, t1630)))
        assertNull(navigator.programAt(EpgSelection(80, t1630)))
        assertNull(navigator.gapAt(EpgSelection(80, t1630)))
    }

    @Test
    fun `initialState acota fila e instante y revela ambos`() {
        val s = navigator.initialState(viewport, NOW_MS - 10 * 24 * HOUR, rowIndex = 500)
        assertEquals(79, s.selection.rowIndex)
        assertEquals(data.coverage.startMs, s.selection.instantMs)
        assertTrue(geometry.timeRangeOf(s.viewport).contains(s.selection.instantMs))
        assertTrue(geometry.visibleRows(s.viewport, data.rowCount).contains(79))
    }

    // ------------------------------------------------------------------ seguimiento del directo

    @Test
    fun `directo - avance pequeno mueve el instante en la misma fila sin desplazar la pantalla`() {
        val start = at(10, NOW_MS)
        val followed = navigator.followInstant(start, NOW_MS + 10 * MINUTE, realignAfterMs = 30 * MINUTE)
        assertEquals(10, followed.selection.rowIndex)
        assertEquals(NOW_MS + 10 * MINUTE, followed.selection.instantMs)
        assertEquals(start.viewport, followed.viewport)
    }

    @Test
    fun `directo - pasado el umbral recoloca una sola vez tras el margen izquierdo`() {
        val start = at(10, NOW_MS)
        val later = NOW_MS + 31 * MINUTE
        val followed = navigator.followInstant(start, later, realignAfterMs = 30 * MINUTE)
        assertEquals(10, followed.selection.rowIndex)
        assertEquals(later, followed.selection.instantMs)
        assertEquals(navigator.jumpToInstant(start, later).viewport, followed.viewport)
        // Un avance más justo después ya no vuelve a mover la pantalla.
        val again = navigator.followInstant(followed, later + MINUTE, realignAfterMs = 30 * MINUTE)
        assertEquals(followed.viewport, again.viewport)
    }
}

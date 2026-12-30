package com.trama.trama.ui.androidtv.epg.render

import android.app.Application
import android.text.TextPaint
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MADRID
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.madrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpgTextCacheTest {

    private val cache = EpgTextCache(maxEntries = 100, zone = MADRID)
    // Robolectric (modo legacy) mide 0 px cualquier texto; se fija una métrica determinista de 10 px/carácter
    // para poder probar la lógica "cabe → sin recorte" y los cubos de anchura.
    private val paint = object : TextPaint() {
        override fun measureText(text: String): Float = text.length * 10f
    }

    @Test
    fun `el mismo titulo y anchura se calcula una vez y se reutiliza`() {
        val title = "Programa largo de prueba" // 24 caracteres → 240 px
        val first = cache.title(7L, title, 200, paint)
        val second = cache.title(7L, title, 203, paint) // mismo cubo de 8 px
        assertSame(first, second)
        assertEquals(1, cache.titleEntries)
        cache.title(7L, title, 216, paint) // otro cubo
        assertEquals(2, cache.titleEntries)
        // Si cabe entero, se devuelve el propio título sin crear entrada por anchura.
        assertSame(title, cache.title(7L, title, 800, paint))
        assertEquals(2, cache.titleEntries)
        assertSame("Otro", cache.title(8L, "Otro", 200, paint))
        assertEquals(2, cache.titleEntries)
    }

    @Test
    fun `sin anchura no hay texto y nunca se pierde el titulo`() {
        assertEquals("", cache.title(1L, "x", 0, paint))
        assertEquals("", cache.title(1L, "x", 7, paint))
        assertTrue(cache.title(2L, "Título", 800, paint).isNotEmpty())
    }

    @Test
    fun `el nombre del dia sigue al instante aunque cambie de dia y vuelva`() {
        val thursday = madrid(2026, 9, 10, 17, 11)
        val friday = madrid(2026, 9, 11, 15, 48)
        val first = cache.weekdayLabel(thursday)
        val second = cache.weekdayLabel(friday)
        val back = cache.weekdayLabel(thursday)
        assertTrue(first != second)
        assertEquals(first, back)
        assertEquals(java.time.DayOfWeek.THURSDAY.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()), back)
        // Valores reales del Streamer (2026-09-10): jueves 13:28 → viernes 11:58 → jueves 13:28.
        val c2 = EpgTextCache(10, MADRID)
        val thu = c2.weekdayLabel(1789039676714L - 7 * 60_000L)
        val fri = c2.weekdayLabel(1789120676714L - 60 * 60_000L)
        // Vuelta paso a paso: pasa por viernes 00:30 de Madrid (todavía jueves en UTC). Con clave
        // por día UTC se cacheaba "viernes" bajo el día del jueves; con clave por día LOCAL, no.
        assertEquals(fri, c2.weekdayLabel(madrid(2026, 9, 11, 0, 30)))
        val thuAgain = c2.weekdayLabel(1789039676714L - 7 * 60_000L)
        assertTrue("$thu / $fri", thu != fri)
        assertEquals(thu, thuAgain)
    }

    @Test
    fun `el horario de la celda y la etiqueta de ahora se formatean una vez`() {
        val start = madrid(2026, 9, 10, 15, 0)
        val range = cache.timeRange(42L, start, start + 90 * 60_000L)
        assertEquals("15:00 - 16:30 | 1h 30m", range)
        assertSame(range, cache.timeRange(42L, start, start + 90 * 60_000L))
        assertEquals("15:07", cache.nowLabel(start + 7 * 60_000L + 30_000L))
        assertSame(cache.nowLabel(start + 7 * 60_000L), cache.nowLabel(start + 7 * 60_000L + 59_000L))
        assertEquals("15:08", cache.nowLabel(start + 8 * 60_000L))
    }

    @Test
    fun `las etiquetas de hora se formatean en la zona indicada y se cachean`() {
        val t = madrid(2026, 9, 10, 14, 30)
        assertEquals("14:30", cache.timeLabel(t))
        assertSame(cache.timeLabel(t), cache.timeLabel(t))
        assertEquals("0:00", cache.timeLabel(madrid(2026, 9, 11, 0, 0)))
    }
}

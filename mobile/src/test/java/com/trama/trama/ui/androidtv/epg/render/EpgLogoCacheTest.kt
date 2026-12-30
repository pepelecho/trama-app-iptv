package com.trama.trama.ui.androidtv.epg.render

import android.app.Application
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpgLogoCacheTest {

    private fun bitmap(size: Int) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)

    @Test
    fun `pide una vez, entrega el bitmap y no reintenta fallidos ni en vuelo`() {
        val cache = EpgLogoCache(maxBytes = 1_000_000)
        assertTrue(cache.shouldRequest("a"))
        assertFalse("en vuelo", cache.shouldRequest("a"))
        val bmp = bitmap(16)
        cache.put("a", bmp)
        assertSame(bmp, cache.get("a"))
        assertFalse("ya cargado", cache.shouldRequest("a"))
        assertTrue(cache.shouldRequest("b"))
        cache.markFailed("b")
        assertNull(cache.get("b"))
        assertFalse("fallido", cache.shouldRequest("b"))
        assertFalse(cache.shouldRequest(""))
    }

    @Test
    fun `se acota por bytes desalojando los menos usados`() {
        val cache = EpgLogoCache(maxBytes = 2 * 16 * 16 * 4)
        cache.put("a", bitmap(16)); cache.put("b", bitmap(16)); cache.put("c", bitmap(16))
        assertEquals(2, cache.entries)
        assertNull(cache.get("a"))
        cache.clear()
        assertEquals(0, cache.entries)
    }
}

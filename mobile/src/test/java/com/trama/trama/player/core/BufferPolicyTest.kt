package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlaybackBufferMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Política de buffering de Media3 ([BufferPolicy]). Verifica que los cinco modos son distintos y
 * progresivos, que MEDIUM tiene los valores documentados (~65-80 s / ~1.2 s / ~2.5 s) y que
 * `prioritizeTimeOverSizeThresholds` queda activo. **No cubre LibVLC** — esa política no depende de
 * esta clase (ver KDoc de [BufferPolicy]).
 */
class BufferPolicyTest {

    private fun policy(mode: PlaybackBufferMode) = BufferPolicy.of(mode, isLive = true)

    @Test
    fun `NONE produce valores menores que SMALL`() {
        val none = policy(PlaybackBufferMode.NONE)
        val small = policy(PlaybackBufferMode.SMALL)
        assertTrue(none.minBufferMs < small.minBufferMs)
        assertTrue(none.maxBufferMs < small.maxBufferMs)
        assertTrue(none.bufferForPlaybackMs < small.bufferForPlaybackMs)
        assertTrue(none.bufferForPlaybackAfterRebufferMs < small.bufferForPlaybackAfterRebufferMs)
    }

    @Test
    fun `SMALL produce valores menores que MEDIUM`() {
        val small = policy(PlaybackBufferMode.SMALL)
        val medium = policy(PlaybackBufferMode.MEDIUM)
        assertTrue(small.minBufferMs < medium.minBufferMs)
        assertTrue(small.maxBufferMs < medium.maxBufferMs)
        assertTrue(small.bufferForPlaybackMs < medium.bufferForPlaybackMs)
        assertTrue(small.bufferForPlaybackAfterRebufferMs < medium.bufferForPlaybackAfterRebufferMs)
    }

    @Test
    fun `MEDIUM produce buffer objetivo menor que LARGE`() {
        val medium = policy(PlaybackBufferMode.MEDIUM)
        val large = policy(PlaybackBufferMode.LARGE)
        assertTrue(medium.maxBufferMs < large.maxBufferMs)
        // bufferForPlaybackMs/bufferForPlaybackAfterRebufferMs: 2026-09-16, MEDIUM y LARGE
        // comparten el mismo suelo empírico 1500/3000 (ver BufferPolicy.of, companion) -- lo que
        // diferencia a los modos ya no es esto, es minBufferMs/maxBufferMs.
        assertTrue(medium.bufferForPlaybackMs <= large.bufferForPlaybackMs)
        assertTrue(medium.bufferForPlaybackAfterRebufferMs <= large.bufferForPlaybackAfterRebufferMs)
        // minBufferMs: MEDIUM ya está en la filosofía de buffer amplio (~50s); LARGE sube por encima.
        assertTrue(medium.minBufferMs < large.minBufferMs)
    }

    @Test
    fun `LARGE produce valores menores que VERY_LARGE`() {
        val large = policy(PlaybackBufferMode.LARGE)
        val veryLarge = policy(PlaybackBufferMode.VERY_LARGE)
        assertTrue(large.minBufferMs < veryLarge.minBufferMs)
        assertTrue(large.maxBufferMs < veryLarge.maxBufferMs)
        assertTrue(large.bufferForPlaybackMs < veryLarge.bufferForPlaybackMs)
        assertTrue(large.bufferForPlaybackAfterRebufferMs < veryLarge.bufferForPlaybackAfterRebufferMs)
    }

    @Test
    fun `MEDIUM tiene los valores documentados -- arranque 1,2s, reanudacion 2,5s, colchon 65-80s`() {
        val medium = policy(PlaybackBufferMode.MEDIUM)
        assertEquals(1_200, medium.bufferForPlaybackMs)
        assertEquals(2_500, medium.bufferForPlaybackAfterRebufferMs)
        assertEquals(65_000, medium.minBufferMs)
        assertEquals(80_000, medium.maxBufferMs)
    }

    @Test
    fun `los cinco modos tienen prioritizeTimeOverSizeThresholds activo`() {
        for (mode in PlaybackBufferMode.entries) {
            assertTrue("$mode", policy(mode).prioritizeTimeOverSizeThresholds)
        }
    }

    @Test
    fun `el default de PlaybackBufferMode es MEDIUM`() {
        assertEquals(PlaybackBufferMode.MEDIUM, PlaybackBufferMode.DEFAULT)
    }

    @Test
    fun `todas las combinaciones son validas para DefaultLoadControl (min mayor o igual que playback y afterRebuffer, max mayor o igual que min)`() {
        for (mode in PlaybackBufferMode.entries) {
            val p = policy(mode)
            assertTrue("$mode minBufferMs>=bufferForPlaybackMs", p.minBufferMs >= p.bufferForPlaybackMs)
            assertTrue("$mode minBufferMs>=bufferForPlaybackAfterRebufferMs", p.minBufferMs >= p.bufferForPlaybackAfterRebufferMs)
            assertTrue("$mode maxBufferMs>=minBufferMs", p.maxBufferMs >= p.minBufferMs)
        }
    }

    @Test
    fun `isLive no cambia el resultado en esta primera implementacion (documentado, no un descuido)`() {
        for (mode in PlaybackBufferMode.entries) {
            assertEquals(BufferPolicy.of(mode, isLive = true), BufferPolicy.of(mode, isLive = false))
        }
    }
}

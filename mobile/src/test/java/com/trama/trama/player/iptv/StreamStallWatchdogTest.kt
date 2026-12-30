package com.trama.trama.player.iptv

import com.trama.trama.player.iptv.StreamStallWatchdog.PlayerPhase
import com.trama.trama.player.iptv.StreamStallWatchdog.Reason
import com.trama.trama.player.iptv.StreamStallWatchdog.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Máquina de estados de [StreamStallWatchdog] con reloj inyectado y muestras sintéticas.
 *
 * Cubre lo que la reconexión IPTV live debe detectar (canal muerto sin `onPlayerError`) y lo que
 * NO debe disparar (pausa, seek, catch-up, buffering con el buffer creciendo, arranque lento).
 */
class StreamStallWatchdogTest {

    private var now = 0L
    private val thr = StreamStallWatchdog.Thresholds()
    private val watchdog = StreamStallWatchdog(thresholds = thr, clock = { now })
    private val stalls = mutableListOf<StreamStallWatchdog.Stall>()

    init {
        watchdog.onStalled = { stalls.add(it) }
    }

    private fun sample(
        phase: PlayerPhase = PlayerPhase.READY,
        playWhenReady: Boolean = true,
        live: Boolean = true,
        started: Boolean = true,
        positionMs: Long = 0L,
        bufferedMs: Long = 0L,
        sinceMediaMs: Long = 60_000L,
        seeking: Boolean = false,
    ) = StreamStallWatchdog.Sample(
        phase = phase,
        playWhenReady = playWhenReady,
        isLiveNonCatchup = live,
        startedPlayback = started,
        positionMs = positionMs,
        bufferedPositionMs = bufferedMs,
        sinceMediaMs = sinceMediaMs,
        seeking = seeking,
    )

    private fun tick(dtMs: Long, s: StreamStallWatchdog.Sample): Verdict {
        now += dtMs
        return watchdog.onSample(s)
    }

    @Test
    fun `catch-up (no live) -- INACTIVE, nunca stall`() {
        var pos = 0L
        repeat(40) {
            val v = tick(1_000, sample(live = false, positionMs = pos, bufferedMs = pos + 5_000))
            assertEquals(Verdict.INACTIVE, v)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `reproduccion sana con progreso -- HEALTHY sin stall`() {
        var pos = 0L
        var buf = 8_000L
        repeat(60) {
            pos += 1_000
            buf += 1_000
            tick(1_000, sample(positionMs = pos, bufferedMs = buf))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `posicion y buffer congelados en READY -- NO_PROGRESS`() {
        // Arranca sano.
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L + it * 1_000L)) }
        // Se congela todo.
        repeat(20) { tick(1_000, sample(positionMs = 5_000L, bufferedMs = 13_000L)) }
        assertEquals(1, stalls.size)
        assertEquals(Reason.NO_PROGRESS, stalls.first().reason)
    }

    @Test
    fun `BUFFERING con el buffer creciendo -- no dispara`() {
        var buf = 2_000L
        repeat(40) {
            buf += 1_000
            tick(1_000, sample(phase = PlayerPhase.BUFFERING, positionMs = 5_000L, bufferedMs = buf))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `BUFFERING atascado sin crecer el buffer -- STUCK_BUFFERING`() {
        repeat(30) {
            tick(1_000, sample(phase = PlayerPhase.BUFFERING, positionMs = 5_000L, bufferedMs = 6_000L))
        }
        assertEquals(1, stalls.size)
        assertEquals(Reason.STUCK_BUFFERING, stalls.first().reason)
    }

    @Test
    fun `IDLE inesperado tras haber reproducido -- UNEXPECTED_IDLE inmediato`() {
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L + it * 1_000L)) }
        tick(1_000, sample(phase = PlayerPhase.IDLE, positionMs = 5_000L, bufferedMs = 13_000L))
        assertEquals(1, stalls.size)
        assertEquals(Reason.UNEXPECTED_IDLE, stalls.first().reason)
    }

    @Test
    fun `ENDED en live tras haber reproducido -- UNEXPECTED_IDLE (stream finito del proveedor)`() {
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L + it * 1_000L)) }
        tick(1_000, sample(phase = PlayerPhase.ENDED, positionMs = 5_000L, bufferedMs = 5_000L))
        assertEquals(1, stalls.size)
        assertEquals(Reason.UNEXPECTED_IDLE, stalls.first().reason)
    }

    @Test
    fun `ENDED sin haber reproducido (catch-up) -- no dispara`() {
        repeat(10) {
            tick(1_000, sample(live = false, phase = PlayerPhase.ENDED, positionMs = 5_000L, bufferedMs = 5_000L))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `pausa del usuario con posicion congelada -- no dispara`() {
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L)) }
        repeat(30) {
            tick(1_000, sample(playWhenReady = false, positionMs = 5_000L, bufferedMs = 8_000L))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `seek en curso con posicion congelada -- no dispara`() {
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L)) }
        repeat(30) {
            tick(1_000, sample(seeking = true, positionMs = 5_000L, bufferedMs = 8_000L))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `arranque lento dentro de la gracia -- no dispara NO_PROGRESS`() {
        // Aún abriendo el canal: nunca hubo primer frame, poco tiempo desde setMedia.
        repeat(10) {
            tick(1_000, sample(phase = PlayerPhase.BUFFERING, started = false, positionMs = 0L, bufferedMs = 0L, sinceMediaMs = it * 1_000L))
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `stall se emite una sola vez`() {
        repeat(5) { tick(1_000, sample(positionMs = it * 1_000L, bufferedMs = 8_000L + it * 1_000L)) }
        repeat(40) { tick(1_000, sample(positionMs = 5_000L, bufferedMs = 13_000L)) }
        assertEquals(1, stalls.size)
        watchdog.reset()
        repeat(40) { tick(1_000, sample(positionMs = 5_000L, bufferedMs = 13_000L)) }
        assertEquals(2, stalls.size)
    }
}

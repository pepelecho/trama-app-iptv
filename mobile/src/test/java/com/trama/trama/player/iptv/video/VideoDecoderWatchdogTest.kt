package com.trama.trama.player.iptv.video

import com.trama.trama.player.iptv.video.VideoDecoderWatchdog.PlayerPhase
import com.trama.trama.player.iptv.video.VideoDecoderWatchdog.Reason
import com.trama.trama.player.iptv.video.VideoDecoderWatchdog.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-3: máquina de estados de [VideoDecoderWatchdog] con reloj inyectado y muestras sintéticas.
 *
 * Cubre exactamente lo que V-3 debe detectar (3 fallos duros de decoder HW) y lo que NO debe
 * disparar (SW, red, drops con clock corriendo = caso HDR `1868968` RUN 5, pausa).
 */
class VideoDecoderWatchdogTest {

    private var now = 0L
    private val thr = VideoDecoderWatchdog.Thresholds()
    private val watchdog = VideoDecoderWatchdog(thresholds = thr, clock = { now })
    private val stalls = mutableListOf<VideoDecoderWatchdog.Stall>()

    init {
        watchdog.onStalled = { stalls.add(it) }
    }

    private fun sample(
        phase: PlayerPhase = PlayerPhase.READY,
        playWhenReady: Boolean = true,
        decoderName: String? = "c2.google.avc.decoder",
        hw: Boolean = true,
        firstFrame: Boolean = true,
        rendered: Int = 0,
        positionMs: Long = 0,
        bufferedMs: Long = 8_000,
        codecErrors: Int = 0,
        videoMime: String? = "video/avc",
    ) = VideoDecoderWatchdog.Sample(
        phase = phase,
        playWhenReady = playWhenReady,
        videoMime = videoMime,
        decoderName = decoderName,
        decoderIsHardware = hw,
        firstFrameRendered = firstFrame,
        renderedFrameCount = rendered,
        positionMs = positionMs,
        bufferedDurationMs = bufferedMs,
        codecErrorCount = codecErrors,
    )

    /** Avanza el reloj y alimenta una muestra. */
    private fun tick(dtMs: Long, s: VideoDecoderWatchdog.Sample): Verdict {
        now += dtMs
        return watchdog.onSample(s)
    }

    @Test
    fun `sin decoder todavia -- INACTIVE`() {
        assertEquals(Verdict.INACTIVE, watchdog.onSample(sample(decoderName = null)))
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `decoder HW sano con progreso de frames y posicion -- HEALTHY sin stall`() {
        var rendered = 0
        var pos = 0L
        repeat(20) {
            rendered += 50
            pos += 1_000
            val v = tick(1_000, sample(rendered = rendered, positionMs = pos))
            assertEquals(Verdict.HEALTHY, v)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `HW sin primer frame con buffer suficiente -- STALLED HW_NO_FIRST_FRAME tras el timeout`() {
        // Antes del timeout: WATCHING.
        assertEquals(Verdict.WATCHING, tick(1_000, sample(firstFrame = false, rendered = 0)))
        assertEquals(Verdict.WATCHING, tick(4_000, sample(firstFrame = false, rendered = 0)))
        assertTrue(stalls.isEmpty())
        // Pasado hwFirstFrameTimeoutMs (6 s) con buffer >= 2 s -> stall.
        val v = tick(2_000, sample(phase = PlayerPhase.BUFFERING, firstFrame = false, rendered = 0))
        assertEquals(Verdict.STALLED, v)
        assertEquals(1, stalls.size)
        assertEquals(Reason.HW_NO_FIRST_FRAME, stalls[0].reason)
    }

    @Test
    fun `HW sin primer frame con buffer ENORME -- camino rapido dispara a los 3s`() {
        val noFrame = { b: Long -> sample(firstFrame = false, rendered = 0, bufferedMs = b) }
        // buffer 25 s (>= 20 s) + 0 frames -> a los 3 s ya es SIN DUDA el decoder, no la red.
        assertEquals(Verdict.WATCHING, tick(1_000, noFrame(25_000))) // elapsed 0
        assertEquals(Verdict.WATCHING, tick(2_000, noFrame(25_000))) // elapsed 2 s < 3 s
        assertTrue(stalls.isEmpty())
        val v = tick(1_500, noFrame(25_000)) // elapsed 3,5 s -> STALLED, sin esperar los 6 s lentos
        assertEquals(Verdict.STALLED, v)
        assertEquals(Reason.HW_NO_FIRST_FRAME, stalls[0].reason)
    }

    @Test
    fun `HW sin primer frame pero SIN buffer -- no dispara (es la red, no el decoder)`() {
        repeat(15) {
            val v = tick(1_000, sample(phase = PlayerPhase.BUFFERING, firstFrame = false, rendered = 0, bufferedMs = 300))
            assertTrue(v == Verdict.WATCHING || v == Verdict.HEALTHY)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `stall duro -- frames y posicion congelados 5s en READY+playing -- STALLED HW_NO_FRAME_PROGRESS`() {
        // Arranque sano.
        tick(1_000, sample(rendered = 50, positionMs = 1_000))
        tick(1_000, sample(rendered = 100, positionMs = 2_000))
        // Congelación total.
        repeat(4) { tick(1_000, sample(rendered = 100, positionMs = 2_000)) }
        assertTrue(stalls.isEmpty())
        val v = tick(1_500, sample(rendered = 100, positionMs = 2_000))
        assertEquals(Verdict.STALLED, v)
        assertEquals(Reason.HW_NO_FRAME_PROGRESS, stalls.single().reason)
    }

    @Test
    fun `caso HDR 1868968 RUN 5 -- rendered congelado pero posicion avanza -- NO dispara`() {
        tick(1_000, sample(rendered = 700, positionMs = 15_000))
        // rendered clavado en 739, la posición sigue avanzando (el audio corre).
        var pos = 15_000L
        repeat(60) {
            pos += 3_000
            val v = tick(2_000, sample(rendered = 739, positionMs = pos))
            assertTrue("no debe marcar stall si la posición avanza", v != Verdict.STALLED)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `decoder SOFTWARE -- el watchdog no actua aunque haya 0 frames`() {
        repeat(20) {
            val v = tick(1_000, sample(decoderName = "c2.android.avc.decoder", hw = false, firstFrame = false, rendered = 0))
            assertEquals(Verdict.HEALTHY, v)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `flood de errores de codec -- STALLED HW_CODEC_ERROR_FLOOD`() {
        tick(1_000, sample(rendered = 50, positionMs = 1_000, codecErrors = 0))
        val v = tick(1_000, sample(rendered = 50, positionMs = 2_000, codecErrors = 12))
        assertEquals(Verdict.STALLED, v)
        assertEquals(Reason.HW_CODEC_ERROR_FLOOD, stalls.single().reason)
    }

    @Test
    fun `pausa (playWhenReady false) no acumula tiempo de stall`() {
        tick(1_000, sample(rendered = 50, positionMs = 1_000))
        // 30 s en pausa con todo congelado.
        repeat(30) { tick(1_000, sample(playWhenReady = false, rendered = 50, positionMs = 1_000)) }
        assertTrue(stalls.isEmpty())
        // Al reanudar, un tick sano no dispara nada.
        val v = tick(1_000, sample(rendered = 100, positionMs = 2_000))
        assertEquals(Verdict.HEALTHY, v)
    }

    @Test
    fun `el stall se emite una sola vez`() {
        repeat(3) { tick(3_000, sample(firstFrame = false, rendered = 0, phase = PlayerPhase.BUFFERING)) }
        // varias muestras más tras el stall
        repeat(5) { tick(1_000, sample(firstFrame = false, rendered = 0, phase = PlayerPhase.BUFFERING)) }
        assertEquals(1, stalls.size)
    }

    @Test
    fun `reset limpia el estado y permite volver a evaluar un decoder nuevo`() {
        repeat(3) { tick(3_000, sample(firstFrame = false, rendered = 0)) }
        assertEquals(1, stalls.size)
        watchdog.reset()
        stalls.clear()
        // decoder distinto, sano
        repeat(10) {
            val v = tick(1_000, sample(decoderName = "c2.android.avc.decoder", hw = false, rendered = 0, firstFrame = false))
            assertSame(Verdict.HEALTHY, v)
        }
        assertTrue(stalls.isEmpty())
    }

    @Test
    fun `caso 4 -- el watchdog no conoce URLs -- dos streams distintos con el mismo sintoma disparan igual`() {
        // Stream A: H.264 / c2.foo.avc  (nombres cualesquiera, sin URL en ningún sitio)
        repeat(3) { tick(3_000, sample(decoderName = "c2.foo.avc.decoder", firstFrame = false, rendered = 0, phase = PlayerPhase.BUFFERING)) }
        assertEquals(1, stalls.size)
        assertEquals(Reason.HW_NO_FIRST_FRAME, stalls[0].reason)

        watchdog.reset(); stalls.clear()

        // Stream B: HEVC / c2.bar.hevc, sin MIME conocido — mismo síntoma, dispara igual
        repeat(3) {
            tick(3_000, sample(decoderName = "c2.bar.hevc.decoder", firstFrame = false, rendered = 0, phase = PlayerPhase.BUFFERING, videoMime = null))
        }
        assertEquals(1, stalls.size)
        assertEquals(Reason.HW_NO_FIRST_FRAME, stalls[0].reason)
    }

    @Test
    fun `player IDLE o ENDED -- INACTIVE`() {
        assertEquals(Verdict.INACTIVE, watchdog.onSample(sample(phase = PlayerPhase.IDLE)))
        assertEquals(Verdict.INACTIVE, watchdog.onSample(sample(phase = PlayerPhase.ENDED)))
        assertNull(stalls.firstOrNull())
    }
}

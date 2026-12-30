package com.trama.trama.player.iptv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SUB-2: [AudioDelayProcessor] — convención de signo de LibVLC.
 *
 * Formato de prueba: 48 kHz, 2 canales, PCM 16-bit → 4 bytes/frame → 192 000 bytes/s.
 * 500 ms = 96 000 bytes.
 */
class AudioDelayProcessorTest {

    private val bytesPer500ms = 96_000

    private fun format() = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

    /** PCM con todos los bytes a 1 (para distinguir datos de silencio, que es 0). */
    private fun pcm(bytes: Int): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).apply {
            repeat(bytes) { put(1) }
            flip()
        }

    private fun start(delayUs: () -> Long): AudioDelayProcessor =
        AudioDelayProcessor(delayUs).apply {
            configure(format())
            flush()
        }

    private fun drain(p: AudioDelayProcessor): ByteArray {
        val out = p.output
        val arr = ByteArray(out.remaining())
        out.get(arr)
        return arr
    }

    @Test
    fun `delay 0 -- passthrough sin cambios`() {
        val p = start { 0L }
        p.queueInput(pcm(4_000))
        val o = drain(p)
        assertEquals(4_000, o.size)
        assertTrue("todo son datos", o.all { it == 1.toByte() })
    }

    @Test
    fun `delay +500ms -- antepone 500ms de silencio (audio mas tarde)`() {
        val p = start { 500_000L }
        p.queueInput(pcm(4_000))
        val o = drain(p)
        assertEquals(bytesPer500ms + 4_000, o.size)
        assertTrue("primeros 96000 = silencio", o.take(bytesPer500ms).all { it == 0.toByte() })
        assertTrue("resto = datos", o.drop(bytesPer500ms).all { it == 1.toByte() })
    }

    @Test
    fun `delay -500ms -- descarta 500ms del principio (audio antes)`() {
        val p = start { -500_000L }
        // 120 000 bytes = 625 ms -> descarta 96 000, quedan 24 000
        p.queueInput(pcm(120_000))
        val o = drain(p)
        assertEquals(24_000, o.size)
        assertTrue(o.all { it == 1.toByte() })
    }

    @Test
    fun `cambio dinamico 0 a +500 -- inserta silencio una sola vez`() {
        var delay = 0L
        val p = start { delay }
        p.queueInput(pcm(4_000))
        assertEquals(4_000, drain(p).size)              // passthrough

        delay = 500_000L
        p.queueInput(pcm(4_000))
        assertEquals(bytesPer500ms + 4_000, drain(p).size) // +silencio (una vez)

        p.queueInput(pcm(4_000))
        assertEquals(4_000, drain(p).size)              // ya no re-inserta
    }

    @Test
    fun `cambio dinamico +500 a 0 -- descarta 500ms (quita el retraso)`() {
        var delay = 500_000L
        val p = start { delay }
        p.queueInput(pcm(4_000)) // aplica +500 (silencio)
        drain(p)

        delay = 0L
        // quitar el retraso = saltar 500ms de audio: descarta 96 000 bytes repartidos
        var produced = 0
        repeat(30) {
            p.queueInput(pcm(4_000))
            produced += drain(p).size
        }
        // 30 * 4000 = 120000 de entrada; se descartan 96000 -> se producen ~24000
        assertEquals(120_000 - bytesPer500ms, produced)
    }

    @Test
    fun `flush reinicia el retraso aplicado (se re-aplica desde cero tras seek)`() {
        val p = start { 500_000L }
        p.queueInput(pcm(4_000))
        assertEquals(bytesPer500ms + 4_000, drain(p).size)

        p.flush()
        p.queueInput(pcm(4_000))
        assertEquals(bytesPer500ms + 4_000, drain(p).size) // vuelve a anteponer el silencio
    }
}

package com.trama.trama.player.iptv.mkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.Log
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * TRAMA: reconstrucción de tramas MPEG audio a partir de bloques MKV mal partidos (remuxes TS→MKV).
 */
class MpegAudioReframerTest {

    @Before
    fun silenceMedia3Log() {
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        ParsableByteArray.setShouldEnforceLimitOnLegacyMethods(true)
    }

    /** MPEG-1 capa III, 128 kbps, 44,1 kHz, joint stereo: trama de 417 bytes, 1152 muestras. */
    private val mp3Header = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x40)
    private val frameSize = 417
    private val frameDurationUs = 1152L * 1_000_000L / 44100L // 26122

    private fun frame(fill: Int): ByteArray = ByteArray(frameSize) { i -> if (i < 4) mp3Header[i] else fill.toByte() }

    private class Sample(val timeUs: Long, val flags: Int, val bytes: ByteArray)

    /** TrackOutput que guarda cada muestra con sus bytes. */
    private class RecordingOutput : TrackOutput {
        val samples = mutableListOf<Sample>()
        private val pending = ByteArrayOutputStream()
        override fun format(format: Format) = Unit
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buf = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(buf, read, length - read)
                if (n == C.RESULT_END_OF_INPUT) break
                read += n
            }
            pending.write(buf, 0, read)
            return read
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buf = ByteArray(length)
            data.readBytes(buf, 0, length)
            pending.write(buf, 0, length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val all = pending.toByteArray()
            assertEquals("tamaño de muestra", size, all.size - offset)
            samples += Sample(timeUs, flags, all.copyOfRange(all.size - offset - size, all.size - offset))
            pending.reset()
        }
    }

    @Test
    fun `tramas partidas entre bloques -- se emite una muestra por trama con tiempos continuos`() {
        val stream = frame(1) + frame(2) + frame(3)
        // Tres bloques con cortes arbitrarios (100, 700, resto), como cargas PES.
        val cuts = listOf(0 until 100, 100 until 700, 700 until stream.size)
        val reframer = MpegAudioReframer()
        val out = RecordingOutput()

        var t = 1_000_000L
        for (cut in cuts) {
            reframer.append(stream, cut.first, cut.count())
            reframer.sampleMetadata(out, t)
            t += 20_000L // marcas de bloque "de PES", no de trama
        }

        assertEquals(3, out.samples.size)
        assertEquals(listOf<Byte>(1, 2, 3), out.samples.map { it.bytes[10] })
        assertTrue(out.samples.all { it.bytes.size == frameSize && it.flags == C.BUFFER_FLAG_KEY_FRAME })
        // La primera trama empieza en el primer bloque (t=1 s); las siguientes siguen el reloj de tramas,
        // no las marcas de los bloques (que aquí van a 20 ms y son falsas).
        assertEquals(1_000_000L, out.samples[0].timeUs)
        assertEquals(1_000_000L + frameDurationUs, out.samples[1].timeUs)
        assertEquals(1_000_000L + 2 * frameDurationUs, out.samples[2].timeUs)
    }

    @Test
    fun `basura delante -- se descarta y se sincroniza en la primera cabecera confirmada`() {
        // Como el empaquetador de VLC, una cabecera solo vale si la siguiente también encaja.
        val garbage = ByteArray(37) { 0x55 }
        val stream = garbage + frame(1) + frame(2)
        val reframer = MpegAudioReframer()
        val out = RecordingOutput()
        reframer.append(stream, 0, stream.size)
        reframer.sampleMetadata(out, 500_000L)

        assertEquals(2, out.samples.size)
        assertEquals(listOf<Byte>(1, 2), out.samples.map { it.bytes[10] })
        assertEquals(500_000L, out.samples[0].timeUs)
    }

    @Test
    fun `bloques alineados (un MKV normal) -- mismo resultado que sin reframer`() {
        val reframer = MpegAudioReframer()
        val out = RecordingOutput()
        for (i in 1..3) {
            val f = frame(i)
            reframer.append(f, 0, f.size)
            reframer.sampleMetadata(out, i * frameDurationUs)
        }
        assertEquals(3, out.samples.size)
        assertEquals(listOf(frameDurationUs, 2 * frameDurationUs, 3 * frameDurationUs), out.samples.map { it.timeUs })
    }

    @Test
    fun `salto -- el reloj se resincroniza con la marca del bloque y se vacía lo pendiente`() {
        val reframer = MpegAudioReframer()
        val out = RecordingOutput()
        val f1 = frame(1)
        reframer.append(f1, 0, 200) // media trama pendiente
        reframer.sampleMetadata(out, 0L)
        reframer.reset()
        val f2 = frame(2)
        reframer.append(f2, 0, f2.size)
        reframer.sampleMetadata(out, 90_000_000L)

        assertEquals(1, out.samples.size)
        assertEquals(2.toByte(), out.samples[0].bytes[10])
        assertEquals(90_000_000L, out.samples[0].timeUs)
    }

    @Test
    fun `findFirstHeaderOffset -- posicion de la primera cabecera plausible`() {
        val reframer = MpegAudioReframer()
        val stream = ByteArray(5) { 0x11 } + frame(1) + frame(2)
        reframer.append(stream, 0, stream.size)
        assertEquals(5, reframer.findFirstHeaderOffset())
        assertEquals(-1, MpegAudioReframer().also { it.append(ByteArray(50), 0, 50) }.findFirstHeaderOffset())
    }
}

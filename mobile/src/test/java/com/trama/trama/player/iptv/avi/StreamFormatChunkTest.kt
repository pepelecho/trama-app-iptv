package com.trama.trama.player.iptv.avi

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Log
import androidx.media3.common.util.ParsableByteArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * TRAMA: el `strf` de audio del extractor AVI vendorizado. El original de Media3 descartaba toda
 * pista con `WAVE_FORMAT_EXTENSIBLE` (0xFFFE), que es la cabecera habitual en los remuxes a AVI
 * con AAC o audio multicanal; aquí se resuelve el códec real a partir del GUID `SubFormat`.
 */
class StreamFormatChunkTest {

    @Before
    fun silenceMedia3Log() {
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        // En JVM, la detección "¿estoy en un test?" de ParsableByteArray revienta con los stubs de
        // Android; se fija a mano (true = límites estrictos, como en los tests de Media3).
        ParsableByteArray.setShouldEnforceLimitOnLegacyMethods(true)
    }

    // --- constructores de bytes --------------------------------------------------------------

    private fun ByteArrayOutputStream.u16(v: Int) { write(v and 0xFF); write((v ushr 8) and 0xFF) }
    private fun ByteArrayOutputStream.u32(v: Int) { u16(v and 0xFFFF); u16((v ushr 16) and 0xFFFF) }

    /** WAVEFORMATEX de 18 bytes + `extra` (cbSize = extra.size). */
    private fun waveFormatEx(tag: Int, channels: Int = 2, rate: Int = 48000, bits: Int = 16, extra: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream()
        out.u16(tag); out.u16(channels); out.u32(rate); out.u32(rate * channels * bits / 8); out.u16(channels * bits / 8); out.u16(bits)
        out.u16(extra.size); out.write(extra)
        return out.toByteArray()
    }

    /** GUID `{tag-0000-0010-8000-00AA00389B71}` tal y como va en disco. */
    private fun baseGuid(tag: Int): ByteArray =
        byteArrayOf(tag.toByte(), (tag ushr 8).toByte(), 0, 0, 0, 0, 0x10, 0, 0x80.toByte(), 0, 0, 0xAA.toByte(), 0, 0x38, 0x9B.toByte(), 0x71)

    /** Bloque WAVEFORMATEXTENSIBLE (22 bytes) + datos de códec. */
    private fun extensible(subFormat: ByteArray, validBits: Int = 16, channelMask: Int = 3, codecData: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream()
        out.u16(validBits); out.u32(channelMask); out.write(subFormat); out.write(codecData)
        return out.toByteArray()
    }

    private fun parseAudio(bytes: ByteArray): StreamFormatChunk? =
        StreamFormatChunk.parseFrom(C.TRACK_TYPE_AUDIO, ParsableByteArray(bytes)) as StreamFormatChunk?

    // --- tests ------------------------------------------------------------------------------

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE con SubFormat AAC -- pista AAC con sus datos de codec`() {
        val asc = byteArrayOf(0x11, 0x90.toByte())
        val chunk = parseAudio(waveFormatEx(0xFFFE, extra = extensible(baseGuid(0xFF), codecData = asc)))

        assertNotNull(chunk)
        assertEquals(MimeTypes.AUDIO_AAC, chunk!!.format.sampleMimeType)
        assertEquals(2, chunk.format.channelCount)
        assertEquals(48000, chunk.format.sampleRate)
        assertEquals(listOf(asc.toList()), chunk.format.initializationData.map { it.toList() })
    }

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE con SubFormat AC-3 (etiqueta 0x2000) -- pista AC-3`() {
        val chunk = parseAudio(waveFormatEx(0xFFFE, channels = 6, extra = extensible(baseGuid(0x2000), channelMask = 0x3F)))
        assertEquals(MimeTypes.AUDIO_AC3, chunk!!.format.sampleMimeType)
        assertEquals(6, chunk.format.channelCount)
    }

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE con GUID Dolby AC-3 de DirectShow -- pista AC-3`() {
        val guid = byteArrayOf(0x2C, 0x80.toByte(), 0x6D, 0xE0.toByte(), 0x46, 0xDB.toByte(), 0xCF.toByte(), 0x11,
            0xB4.toByte(), 0xD1.toByte(), 0x00, 0x80.toByte(), 0x5F, 0x6C, 0xBB.toByte(), 0xEA.toByte())
        val chunk = parseAudio(waveFormatEx(0xFFFE, extra = extensible(guid)))
        assertEquals(MimeTypes.AUDIO_AC3, chunk!!.format.sampleMimeType)
    }

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE con PCM 24 bits -- pista raw con codificacion 24 bits`() {
        val chunk = parseAudio(waveFormatEx(0xFFFE, bits = 24, extra = extensible(baseGuid(0x1), validBits = 24)))
        assertEquals(MimeTypes.AUDIO_RAW, chunk!!.format.sampleMimeType)
        assertEquals(C.ENCODING_PCM_24BIT, chunk.format.pcmEncoding)
    }

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE con SubFormat desconocido -- se descarta sin lanzar`() {
        val unknown = ByteArray(16) { 0x5A }
        assertNull(parseAudio(waveFormatEx(0xFFFE, extra = extensible(unknown))))
    }

    @Test
    fun `WAVE_FORMAT_EXTENSIBLE truncado (cbSize menor que 22) -- se descarta sin lanzar`() {
        assertNull(parseAudio(waveFormatEx(0xFFFE, extra = ByteArray(10))))
    }

    @Test
    fun `AAC sin AudioSpecificConfig -- se sintetiza AAC-LC`() {
        val chunk = parseAudio(waveFormatEx(0xFF, channels = 2, rate = 44100))
        assertEquals(MimeTypes.AUDIO_AAC, chunk!!.format.sampleMimeType)
        assertEquals(1, chunk.format.initializationData.size)
        // AAC-LC (objeto 2), índice de 44100 Hz = 4, 2 canales -> 0x12 0x10.
        assertEquals(listOf(0x12.toByte(), 0x10.toByte()), chunk.format.initializationData[0].toList())
    }

    @Test
    fun `HE-AAC 0x1610 con HEAACWAVEINFO raw -- se salta la cabecera y se queda con el ASC`() {
        val asc = byteArrayOf(0x2B, 0x92.toByte(), 0x08, 0x00)
        val heaacInfo = ByteArray(12) // wPayloadType = 0 (raw) y resto a cero.
        val chunk = parseAudio(waveFormatEx(0x1610, extra = heaacInfo + asc))
        assertEquals(MimeTypes.AUDIO_AAC, chunk!!.format.sampleMimeType)
        assertEquals(asc.toList(), chunk.format.initializationData[0].toList())
    }

    @Test
    fun `etiquetas clasicas -- mismo resultado que el original de Media3`() {
        assertEquals(MimeTypes.AUDIO_MPEG, parseAudio(waveFormatEx(0x55))!!.format.sampleMimeType)
        assertEquals(MimeTypes.AUDIO_AC3, parseAudio(waveFormatEx(0x2000))!!.format.sampleMimeType)
        assertEquals(MimeTypes.AUDIO_DTS, parseAudio(waveFormatEx(0x2001))!!.format.sampleMimeType)
        assertEquals(MimeTypes.AUDIO_MPEG_L2, parseAudio(waveFormatEx(0x50))!!.format.sampleMimeType)
        val pcm = parseAudio(waveFormatEx(0x1, bits = 16))!!.format
        assertEquals(MimeTypes.AUDIO_RAW, pcm.sampleMimeType)
        assertEquals(C.ENCODING_PCM_16BIT, pcm.pcmEncoding)
        assertNull(parseAudio(waveFormatEx(0x0161))) // WMA: sin decodificador en Android.
    }

    @Test
    fun `resolveSubFormatTag -- solo GUIDs derivados del base`() {
        assertEquals(0x2000, StreamFormatChunk.resolveSubFormatTag(baseGuid(0x2000)))
        assertEquals(C.INDEX_UNSET, StreamFormatChunk.resolveSubFormatTag(ByteArray(16) { 1 }))
    }
}

package com.trama.trama.player.iptv.mkv

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Log
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * TRAMA: la capa MPEG real se decide por la cabecera del primer paquete, no por la etiqueta
 * `A_MPEG/L2` / `A_MPEG/L3` del contenedor (los remuxes de capturas DVB suelen mentir).
 */
class MpegAudioLayerProbeTest {

    @Before
    fun silenceMedia3Log() {
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    /** MPEG-1 capa II, 192 kbps, 48 kHz, estéreo. */
    private val mp2Header = byteArrayOf(0xFF.toByte(), 0xFD.toByte(), 0xA4.toByte(), 0x00)

    /** MPEG-1 capa III, 128 kbps, 44,1 kHz, joint stereo. */
    private val mp3Header = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x40)

    private fun labeled(mime: String, rate: Int = 48000, channels: Int = 2): Format =
        Format.Builder().setSampleMimeType(mime).setSampleRate(rate).setChannelCount(channels).setCodecs("mp4a.40.34").build()

    @Test
    fun `etiqueta L3 pero cabecera capa 2 -- se corrige a audio mpeg-L2`() {
        val corrected = MpegAudioLayerProbe.correctedFormat(labeled(MimeTypes.AUDIO_MPEG), mp2Header, 0)

        assertNotNull(corrected)
        assertEquals(MimeTypes.AUDIO_MPEG_L2, corrected!!.sampleMimeType)
        assertEquals(48000, corrected.sampleRate)
        assertEquals(2, corrected.channelCount)
        assertNull(corrected.codecs)
    }

    @Test
    fun `etiqueta L2 pero cabecera capa 3 -- se corrige a audio mpeg y a la tasa real`() {
        val corrected = MpegAudioLayerProbe.correctedFormat(labeled(MimeTypes.AUDIO_MPEG_L2), mp3Header, 0)

        assertNotNull(corrected)
        assertEquals(MimeTypes.AUDIO_MPEG, corrected!!.sampleMimeType)
        assertEquals(44100, corrected.sampleRate)
        assertEquals(2, corrected.channelCount)
    }

    @Test
    fun `etiqueta correcta -- no se toca el formato`() {
        assertNull(MpegAudioLayerProbe.correctedFormat(labeled(MimeTypes.AUDIO_MPEG, rate = 44100), mp3Header, 0))
        assertNull(MpegAudioLayerProbe.correctedFormat(labeled(MimeTypes.AUDIO_MPEG_L2), mp2Header, 0))
    }

    @Test
    fun `bytes sin cabecera valida -- no se corrige ni se lanza`() {
        val garbage = byteArrayOf(0, 0, 0, 0)
        assertNull(MpegAudioLayerProbe.parseHeader(garbage, 0))
        assertNull(MpegAudioLayerProbe.correctedFormat(labeled(MimeTypes.AUDIO_MPEG), garbage, 0))
    }

    @Test
    fun `cabecera con desplazamiento`() {
        val buffer = byteArrayOf(0x11, 0x22) + mp2Header
        assertEquals(MimeTypes.AUDIO_MPEG_L2, MpegAudioLayerProbe.parseHeader(buffer, 2)!!.mimeType)
    }

    @Test
    fun `isMpegAudio -- las tres capas y nada mas`() {
        assertTrue(MpegAudioLayerProbe.isMpegAudio(MimeTypes.AUDIO_MPEG))
        assertTrue(MpegAudioLayerProbe.isMpegAudio(MimeTypes.AUDIO_MPEG_L1))
        assertTrue(MpegAudioLayerProbe.isMpegAudio(MimeTypes.AUDIO_MPEG_L2))
        assertFalse(MpegAudioLayerProbe.isMpegAudio(MimeTypes.AUDIO_AAC))
        assertFalse(MpegAudioLayerProbe.isMpegAudio(null))
    }
}

package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Arquitectura de motores: las **9 combinaciones** motor × modo, con el foco en la regla
 * deliberada de `Media3 + Software`:
 *  - MÓVIL → nuestro `FfmpegVideoRenderer` (comportamiento de referencia).
 *  - TV    → decoder SW propio de Media3, **sin** nuestro FFmpeg de vídeo.
 */
class EngineDecodePolicyTest {

    private fun resolve(engine: PlayerEngineType, mode: VideoDecoderMode, tv: Boolean) =
        EngineDecodePolicy.resolve(engine, mode, PlaybackDeviceType.of(tv))

    // --- Media3 · MÓVIL ----------------------------------------------------------------------

    @Test
    fun `Media3 + Hardware + movil`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.HARDWARE, tv = false)
        assertEquals(EffectiveVideoDecoder.MEDIA3_HARDWARE, r.effectiveDecoder)
        assertTrue(r.allowCustomFfmpegVideo)
    }

    @Test
    fun `Media3 + Software + movil = FFmpeg actual`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.SOFTWARE, tv = false)
        assertEquals(EffectiveVideoDecoder.FFMPEG, r.effectiveDecoder)
        assertTrue("móvil: el selector puede enrutar a FfmpegVideoRenderer", r.allowCustomFfmpegVideo)
    }

    @Test
    fun `Media3 + Automatico + movil`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.AUTO, tv = false)
        assertEquals(EffectiveVideoDecoder.MEDIA3_AUTO, r.effectiveDecoder)
        assertTrue(r.allowCustomFfmpegVideo)
    }

    // --- Media3 · TV -----------------------------------------------------------------------

    @Test
    fun `Media3 + Hardware + TV`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.HARDWARE, tv = true)
        assertEquals(EffectiveVideoDecoder.MEDIA3_HARDWARE, r.effectiveDecoder)
        assertFalse(r.allowCustomFfmpegVideo)
    }

    @Test
    fun `Media3 + Software + TV = SIN nuestro FFmpeg`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.SOFTWARE, tv = true)
        assertEquals(EffectiveVideoDecoder.MEDIA3_SOFTWARE, r.effectiveDecoder)
        assertFalse("TV: nunca nuestro FfmpegVideoRenderer de vídeo", r.allowCustomFfmpegVideo)
    }

    @Test
    fun `Media3 + Automatico + TV -- sin FFmpeg de video`() {
        val r = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.AUTO, tv = true)
        assertEquals(EffectiveVideoDecoder.MEDIA3_AUTO, r.effectiveDecoder)
        assertFalse(r.allowCustomFfmpegVideo)
    }

    // --- LibVLC (idéntico en móvil y TV; no usa FFmpeg de vídeo) ----------------------------

    @Test
    fun `LibVLC + Hardware`() {
        for (tv in listOf(false, true)) {
            val r = resolve(PlayerEngineType.LIBVLC, VideoDecoderMode.HARDWARE, tv)
            assertEquals(EffectiveVideoDecoder.LIBVLC_HARDWARE, r.effectiveDecoder)
            assertFalse(r.allowCustomFfmpegVideo)
        }
    }

    @Test
    fun `LibVLC + Software`() {
        for (tv in listOf(false, true)) {
            val r = resolve(PlayerEngineType.LIBVLC, VideoDecoderMode.SOFTWARE, tv)
            assertEquals(EffectiveVideoDecoder.LIBVLC_SOFTWARE, r.effectiveDecoder)
        }
    }

    @Test
    fun `LibVLC + Automatico`() {
        for (tv in listOf(false, true)) {
            val r = resolve(PlayerEngineType.LIBVLC, VideoDecoderMode.AUTO, tv)
            assertEquals(EffectiveVideoDecoder.LIBVLC_AUTO, r.effectiveDecoder)
        }
    }

    @Test
    fun `la linea de log contiene las cuatro dimensiones`() {
        val line = resolve(PlayerEngineType.MEDIA3, VideoDecoderMode.SOFTWARE, tv = true).logLine()
        assertTrue(line.contains("PlaybackEngine=MEDIA3"))
        assertTrue(line.contains("DecodeMode=SOFTWARE"))
        assertTrue(line.contains("DeviceType=TV"))
        assertTrue(line.contains("EffectiveDecoder=MEDIA3_SOFTWARE"))
    }
}

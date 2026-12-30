package com.trama.trama.ui.fragments.settings

import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V-6 — orden del selector de motor y opciones de decodificación de vídeo por plataforma.
 * (Solo la parte pura, sin `Context`: `modes`/`modeAt`/`indexOf` y `MODES`.)
 */
class PlaybackSelectorPolicyTest {

    // --- Selector de motor -------------------------------------------------------------------

    @Test
    fun `el selector de motor muestra Media3 antes que LibVLC`() {
        assertEquals(
            listOf(PlayerEngineType.MEDIA3, PlayerEngineType.LIBVLC),
            PlayerEngineOptions.MODES
        )
        assertEquals(PlayerEngineType.MEDIA3, PlayerEngineOptions.MODES.first())
    }

    @Test
    fun `los dos motores siguen disponibles`() {
        assertEquals(
            setOf(PlayerEngineType.MEDIA3, PlayerEngineType.LIBVLC),
            PlayerEngineOptions.MODES.toSet()
        )
    }

    // --- Decodificación de vídeo: móvil ----------------------------------------------------------

    @Test
    fun `movil -- Hardware, Auto y Software siguen disponibles`() {
        val movil = PlaybackDecoderOptions.modes(
            defaultMode = PlaybackPlatformDefaults.MOBILE.videoDecoderMode
        )
        assertEquals(
            setOf(VideoDecoderMode.SOFTWARE, VideoDecoderMode.HARDWARE, VideoDecoderMode.AUTO),
            movil.toSet()
        )
        assertEquals(3, movil.size)
    }

    // --- Decodificación de vídeo: TV -----------------------------------------------------------

    @Test
    fun `TV -- se ofrecen las 3 opciones para los dos motores`() {
        val tv = PlaybackDecoderOptions.modes(
            defaultMode = PlaybackPlatformDefaults.ANDROID_TV.videoDecoderMode
        )
        assertEquals(
            listOf(VideoDecoderMode.HARDWARE, VideoDecoderMode.SOFTWARE, VideoDecoderMode.AUTO),
            tv
        )
    }

    @Test
    fun `TV -- modeAt e indexOf consistentes`() {
        val default = PlaybackPlatformDefaults.ANDROID_TV.videoDecoderMode
        assertEquals(VideoDecoderMode.HARDWARE, PlaybackDecoderOptions.modeAt(0, default))
        assertEquals(VideoDecoderMode.SOFTWARE, PlaybackDecoderOptions.modeAt(1, default))
        assertEquals(VideoDecoderMode.AUTO, PlaybackDecoderOptions.modeAt(2, default))
        assertEquals(1, PlaybackDecoderOptions.indexOf(VideoDecoderMode.SOFTWARE, default))
    }
}

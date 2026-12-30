package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlayerEngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Fase 1: `PlayerEngineFactory` enruta MEDIA3 → IptvPlaybackEngine y LIBVLC → VlcEngine.
 * Se prueba el enrutado puro [PlayerEngineFactory.selectEngine] (sin Android): que cada tipo
 * elige su rama y **no evalúa** la del otro motor.
 */
class PlayerEngineFactorySelectionTest {

    @Test
    fun `MEDIA3 elige la rama Media3 y no construye el motor LibVLC`() {
        var libVlcBuilt = false
        val picked = PlayerEngineFactory.selectEngine(
            type = PlayerEngineType.MEDIA3,
            libVlc = { libVlcBuilt = true; "libvlc" },
            media3 = { "media3" }
        )
        assertEquals("media3", picked)
        assertFalse("la rama LibVLC no debe evaluarse", libVlcBuilt)
    }

    @Test
    fun `LIBVLC elige la rama LibVLC y no construye el motor Media3`() {
        var media3Built = false
        val picked = PlayerEngineFactory.selectEngine(
            type = PlayerEngineType.LIBVLC,
            libVlc = { "libvlc" },
            media3 = { media3Built = true; "media3" }
        )
        assertEquals("libvlc", picked)
        assertFalse("la rama Media3 no debe evaluarse", media3Built)
    }
}

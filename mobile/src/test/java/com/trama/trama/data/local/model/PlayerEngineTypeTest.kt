package com.trama.trama.data.local.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * V-6: persistencia MEDIA3 ↔ configuración y LIBVLC ↔ configuración + default de instalación nueva.
 * El round-trip real de `AppConfig.playerEngineType` en Room pasa por
 * `storageValue` / [PlayerEngineType.fromStorage] (ver `UserSettingsEntity`).
 */
class PlayerEngineTypeTest {

    @Test
    fun `el motor por defecto (sin configuracion previa) es Media3`() {
        assertSame(PlayerEngineType.MEDIA3, PlayerEngineType.DEFAULT)
    }

    @Test
    fun `MEDIA3 se persiste como media3`() {
        assertEquals("media3", PlayerEngineType.MEDIA3.storageValue)
    }

    @Test
    fun `MEDIA3 hace round-trip a traves del valor almacenado`() {
        assertSame(
            PlayerEngineType.MEDIA3,
            PlayerEngineType.fromStorage(PlayerEngineType.MEDIA3.storageValue)
        )
    }

    @Test
    fun `LIBVLC hace round-trip a traves del valor almacenado`() {
        assertSame(
            PlayerEngineType.LIBVLC,
            PlayerEngineType.fromStorage(PlayerEngineType.LIBVLC.storageValue)
        )
    }

    @Test
    fun `usuarios existentes (valores heredados) se quedan en LibVLC, nunca a MEDIA3`() {
        // 'ffmpeg' es el valor persistido de las instalaciones actuales; 'libvlc'/'auto' son
        // perfiles heredados de selectores antiguos. Ninguno se migra a Media3.
        listOf("ffmpeg", "libvlc", "auto", "FFMPEG", "  libvlc ").forEach { raw ->
            assertSame("valor=$raw", PlayerEngineType.LIBVLC, PlayerEngineType.fromStorage(raw))
        }
    }

    @Test
    fun `sin valor previo o valor desconocido -- Media3 (nuevo default)`() {
        listOf(null, "", "   ", "exoplayer", "basura").forEach { raw ->
            assertSame("valor=$raw", PlayerEngineType.MEDIA3, PlayerEngineType.fromStorage(raw))
        }
    }

    @Test
    fun `fromStorage tolera mayusculas y espacios`() {
        assertSame(PlayerEngineType.MEDIA3, PlayerEngineType.fromStorage("  MEDIA3 "))
    }
}

package com.trama.trama.data.local.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V-6: instalación nueva (móvil y TV) → motor Media3. TV además con decoder de vídeo por hardware.
 * Los usuarios existentes NO se ven afectados (tienen fila persistida; ver [PlayerEngineTypeTest]
 * y `UserSettingsStore.ensureMigrated`, que solo aplica estos defaults cuando NO hay fila previa).
 */
class PlaybackPlatformDefaultsEngineTest {

    @Test
    fun `default de instalacion nueva en movil -- Media3`() {
        assertEquals(
            PlayerEngineType.MEDIA3,
            PlaybackPlatformDefaults.MOBILE.playerEngineType
        )
    }

    @Test
    fun `default de instalacion nueva en TV -- Media3 + decoder video HARDWARE`() {
        assertEquals(
            PlayerEngineType.MEDIA3,
            PlaybackPlatformDefaults.ANDROID_TV.playerEngineType
        )
        assertEquals(
            VideoDecoderMode.HARDWARE,
            PlaybackPlatformDefaults.ANDROID_TV.videoDecoderMode
        )
    }

    @Test
    fun `freshInstall movil -- Media3`() {
        val config = AppConfig.freshInstall(
            legacyGeneral = null,
            platformDefaults = PlaybackPlatformDefaults.MOBILE
        )
        assertEquals(PlayerEngineType.MEDIA3, config.playerEngineType)
    }

    @Test
    fun `freshInstall TV -- Media3 + HARDWARE por defecto`() {
        val config = AppConfig.freshInstall(
            legacyGeneral = null,
            platformDefaults = PlaybackPlatformDefaults.ANDROID_TV
        )
        assertEquals(PlayerEngineType.MEDIA3, config.playerEngineType)
        // TV arranca en HARDWARE por defecto; el usuario puede cambiar a Software/Auto (válido:
        // en TV, Media3 + Software = decoder SW propio de Media3, sin nuestro FFmpeg de vídeo).
        assertEquals(VideoDecoderMode.HARDWARE, config.videoDecoderMode)
    }
}

package com.trama.trama.player.iptv.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FASE 2 — verificación en dispositivo de la integración del decoder de audio FFmpeg de Media3.
 *
 * Requiere que `media3-ffmpeg/src/main/jniLibs/<abi>/libffmpegJNI.so` esté vendorizada
 * (artefacto del workflow `build-media3-ffmpeg.yml`). Sin ella, `isAvailable()` es `false` y
 * este test falla a propósito con un mensaje que lo explica.
 *
 * Ejecutar:  ./gradlew :mobile:connectedDebugAndroidTest
 * o desde Android Studio con un dispositivo/emulador conectado.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class FfmpegAudioSupportInstrumentedTest {

    @Test
    fun ffmpegAudioLibraryLoadsAndExposesTheEnabledDecoders() {
        val report = FfmpegAudioSupport.report()
        FfmpegAudioSupport.logReport()

        assertTrue(
            "FfmpegLibrary.isAvailable() == false. ¿Falta libffmpegJNI.so en " +
                "media3-ffmpeg/src/main/jniLibs/<abi>/? (lanzar build-media3-ffmpeg.yml y vendorizar)",
            report.libraryAvailable
        )
        assertTrue("FfmpegLibrary.getVersion() nulo pese a isAvailable()", report.version != null)

        // Todos los códecs de la lista IPTV deben estar en el build compilado (ENABLED_DECODERS
        // del workflow). Coherente con FfmpegLibrary.getCodecName: DTS/DTS-HD -> 'dca',
        // E-AC3 JOC -> 'eac3', G.711 -> pcm_alaw/pcm_mulaw.
        val missing = report.codecs.filterNot { it.supported }.map { it.label }
        assertTrue("Decoders FFmpeg no disponibles: $missing", missing.isEmpty())
    }

    @Test
    fun ffmpegLibraryApiIsCallableWithoutCrashing() {
        // No exige la .so: solo que las APIs de Media3 1.11.0 respondan sin lanzar.
        FfmpegLibrary.isAvailable()
        FfmpegLibrary.getVersion()
        FfmpegLibrary.supportsFormat(androidx.media3.common.MimeTypes.AUDIO_E_AC3)
    }
}

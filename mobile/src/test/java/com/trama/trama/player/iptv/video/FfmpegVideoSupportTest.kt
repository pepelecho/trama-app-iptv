package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-5.1: parte **pura** de [FfmpegVideoSupport] — códec + bit depth + HDR validados end-to-end.
 * La comprobación nativa (`FfmpegLibrary`) solo se prueba en dispositivo.
 *
 * Caracterización en dispositivo real (Pixel 10 Pro):
 *  - H.264 8-bit SDR (`50321`, `965560`) → PLAYING.
 *  - HEVC Main 8-bit SDR 4K (`965617`) → PLAYING (imagen correcta).
 *  - HEVC Main10 HLG (`1868968`) → `yuv420p10le`, JNI lo rechaza → FAIL.
 */
@OptIn(UnstableApi::class)
class FfmpegVideoSupportTest {

    private fun supported(mime: String, bitDepth: Int = 8, hdr: HdrType = HdrType.SDR) =
        FfmpegVideoSupport.isEndToEndSupported(mime, bitDepth, hdr)

    @Test
    fun `H264 8-bit SDR -- soportado`() {
        assertTrue(supported(MimeTypes.VIDEO_H264, 8, HdrType.SDR))
        assertTrue(supported(MimeTypes.VIDEO_H264, 8, HdrType.UNKNOWN))
        assertTrue(supported(MimeTypes.VIDEO_H264, Format.NO_VALUE, HdrType.UNKNOWN))
    }

    @Test
    fun `MPEG-1_2 8-bit -- soportado (V-5_2)`() {
        assertTrue(supported(MimeTypes.VIDEO_MPEG2, 8, HdrType.SDR))
        assertTrue(supported(MimeTypes.VIDEO_MPEG2, Format.NO_VALUE, HdrType.UNKNOWN))
        assertTrue(supported(MimeTypes.VIDEO_MPEG, Format.NO_VALUE, HdrType.UNKNOWN))
    }

    @Test
    fun `HEVC -- NO soportado en V-5_1 (decodifica pero 4K no va en tiempo real, sin canal 1080p)`() {
        assertFalse(supported(MimeTypes.VIDEO_H265, 8, HdrType.SDR))
        assertFalse(supported(MimeTypes.VIDEO_H265, 8, HdrType.UNKNOWN))
        assertFalse(supported(MimeTypes.VIDEO_H265, 10, HdrType.HLG))
    }

    @Test
    fun `10-bit H264 -- NO soportado (yuv420p10le rechazado por el JNI)`() {
        assertFalse(supported(MimeTypes.VIDEO_H264, 10, HdrType.SDR))
        assertFalse(supported(MimeTypes.VIDEO_H264, 12, HdrType.SDR))
    }

    // --- canDeliverPixelFormat: lo que el JNI entrega, independiente del códec --------------

    @Test
    fun `canDeliverPixelFormat -- 8-bit SDR o desconocido, cualquier codec`() {
        assertTrue(FfmpegVideoSupport.canDeliverPixelFormat(8, HdrType.SDR))
        assertTrue(FfmpegVideoSupport.canDeliverPixelFormat(Format.NO_VALUE, HdrType.UNKNOWN))
        assertTrue(FfmpegVideoSupport.canDeliverPixelFormat(8, HdrType.UNKNOWN))
    }

    @Test
    fun `canDeliverPixelFormat -- 10-bit NO (yuv420p10le), aunque sea SDR`() {
        // 2026-10-02 emulador: HEVC Main10 4K SDR -> el TrackSelector daba la pista a FFmpeg y
        // el JNI descartaba 20 frames seguidos. Este es el filtro que lo impide en supportsFormat.
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(10, HdrType.SDR))
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(10, HdrType.UNKNOWN))
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(12, HdrType.SDR))
    }

    @Test
    fun `canDeliverPixelFormat -- HDR NO, aunque sea 8-bit`() {
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(8, HdrType.HLG))
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(8, HdrType.HDR10))
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(Format.NO_VALUE, HdrType.DOLBY_VISION))
    }

    @Test
    fun `canDeliverPixelFormat(Format) -- lee luma y transfer del ColorInfo`() {
        val hevc10 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setColorInfo(
                androidx.media3.common.ColorInfo.Builder()
                    .setLumaBitdepth(10).setChromaBitdepth(10)
                    .setColorTransfer(androidx.media3.common.C.COLOR_TRANSFER_SDR)
                    .build()
            )
            .build()
        assertFalse(FfmpegVideoSupport.canDeliverPixelFormat(hevc10))

        val h264NoColor = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()
        assertTrue(FfmpegVideoSupport.canDeliverPixelFormat(h264NoColor))
    }

    @Test
    fun `HDR 8-bit H264 -- NO soportado (presentacion HDR es V-6)`() {
        assertFalse(supported(MimeTypes.VIDEO_H264, 8, HdrType.HLG))
        assertFalse(supported(MimeTypes.VIDEO_H264, 8, HdrType.HDR10))
        assertFalse(supported(MimeTypes.VIDEO_H264, 8, HdrType.HDR10_PLUS))
        assertFalse(supported(MimeTypes.VIDEO_H264, 8, HdrType.DOLBY_VISION))
    }

    @Test
    fun `VP9 Profile 0 8-bit SDR -- soportado (V-5_3, validado en dispositivo)`() {
        // Promovido en V-5.3 Fase C tras validar 720p/1080p end-to-end en tiempo real.
        // NO cambia la prioridad: en AUTO, MediaCodec HW/SW VP9 se comprueba ANTES (ver
        // IptvVideoDecoderSelectorTest); FFmpeg es fallback puro.
        assertTrue(supported(MimeTypes.VIDEO_VP9, 8, HdrType.SDR))
        assertTrue(supported(MimeTypes.VIDEO_VP9, 8, HdrType.UNKNOWN))
        assertTrue(supported(MimeTypes.VIDEO_VP9, Format.NO_VALUE, HdrType.UNKNOWN))
    }

    @Test
    fun `VP9 10-bit o HDR -- NO soportado (Profile 2 = yuv420p10le, es V-6)`() {
        assertFalse(supported(MimeTypes.VIDEO_VP9, 10, HdrType.SDR))
        assertFalse(supported(MimeTypes.VIDEO_VP9, 12, HdrType.SDR))
        assertFalse(supported(MimeTypes.VIDEO_VP9, 8, HdrType.HLG))
        assertFalse(supported(MimeTypes.VIDEO_VP9, 8, HdrType.HDR10))
        assertFalse(supported(MimeTypes.VIDEO_VP9, 10, HdrType.HLG))
    }

    @Test
    fun `codecs sin decoder compilado -- NO soportado`() {
        assertFalse(supported(MimeTypes.VIDEO_AV1, 8, HdrType.SDR))
        assertFalse(supported(MimeTypes.VIDEO_MP4V, 8, HdrType.SDR))
    }

    @Test
    fun `canDecode(video) sin nativo disponible -- false en JVM`() {
        // En tests JVM FfmpegLibrary.isAvailable() = false → canDecode siempre false aunque el
        // códec sea de los validados.
        val v = StreamVideoInfo(
            sampleMimeType = MimeTypes.VIDEO_H264, codecs = null, codecProfile = 8, codecLevel = 0,
            width = 1920, height = 1080, frameRate = 25f, colorInfo = null,
            lumaBitdepth = 8, chromaBitdepth = 8, hdrStaticInfo = null, hdrType = HdrType.SDR,
        )
        assertFalse(FfmpegVideoSupport.canDecode(v))
    }
}

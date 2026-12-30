package com.trama.trama.player.iptv.ffmpeg

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.ffmpeg.FfmpegVideoDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-4: partes de [FfmpegVideoDecoder] que no tocan código nativo (mime types y extradata).
 * La decodificación real solo se prueba en dispositivo (necesita `libffmpegJNI.so` con vídeo).
 */
class FfmpegVideoDecoderStaticTest {

    @Test
    fun `isVideoMimeType -- H264, HEVC, MPEG-1_2 y VP9`() {
        assertTrue(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_H264))
        assertTrue(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_H265))
        assertTrue(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_MPEG2)) // V-5.2
        assertTrue(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_MPEG))  // V-5.2
        assertTrue(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_VP9))   // V-5.3 (Fase A)
        assertFalse(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.VIDEO_AV1))
        assertFalse(FfmpegVideoDecoder.isVideoMimeType(MimeTypes.AUDIO_E_AC3))
        assertFalse(FfmpegVideoDecoder.isVideoMimeType(null))
    }

    @Test
    fun `getExtraData -- concatena SPS+PPS de initializationData`() {
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42)
        val pps = byteArrayOf(0, 0, 0, 1, 0x68, 0xCE.toByte())
        val format = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setInitializationData(listOf(sps, pps))
            .build()
        assertArrayEquals(sps + pps, FfmpegVideoDecoder.getExtraData(format))
    }

    @Test
    fun `getExtraData -- null si no hay initializationData`() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()
        assertNull(FfmpegVideoDecoder.getExtraData(format))
    }

    @Test
    fun `codigos de error -- contrato LINT con ffmpeg_video_jni_cc`() {
        assertTrue(FfmpegVideoDecoder.VIDEO_DECODER_OK == 0)
        assertTrue(FfmpegVideoDecoder.VIDEO_DECODER_NO_FRAME == 1)
        assertTrue(FfmpegVideoDecoder.VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT == -3)
    }
}

package com.trama.trama.player.iptv.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * V-3: [VideoDecoderSessionBlocklist] — memoria temporal de sesión. Emparejamiento por
 * [VideoDecoderKey] (mime/profile/level/resolución/HDR), sin fps.
 */
class VideoDecoderSessionBlocklistTest {

    private val h264_1080 = VideoDecoderKey("video/avc", profile = 8, level = 4096, width = 1920, height = 1080, hdr = HdrType.SDR)
    private val h264_576 = VideoDecoderKey("video/avc", profile = 8, level = 512, width = 1024, height = 576, hdr = HdrType.SDR)

    private fun session(key: VideoDecoderKey) = KnownBadDecoderSession(
        key = key, device = "Pixel 10 Pro", frameRate = 50f,
        decoder = "c2.google.avc.decoder", failureReason = "HW_NO_FIRST_FRAME",
    )

    @Test
    fun `bloquea y encuentra por clave exacta`() {
        val list = VideoDecoderSessionBlocklist()
        assertNull(list.hardwareBlock(h264_1080))
        list.blockHardware(h264_1080, session(h264_1080))
        assertNotNull(list.hardwareBlock(h264_1080))
        assertEquals("HW_NO_FIRST_FRAME", list.hardwareBlock(h264_1080)!!.failureReason)
    }

    @Test
    fun `no bloquea otra resolucion del mismo codec`() {
        val list = VideoDecoderSessionBlocklist()
        list.blockHardware(h264_1080, session(h264_1080))
        assertNull("50321 (576p) no debe quedar bloqueado por 965560 (1080p)", list.hardwareBlock(h264_576))
    }

    @Test
    fun `blockHardware es idempotente`() {
        val list = VideoDecoderSessionBlocklist()
        list.blockHardware(h264_1080, session(h264_1080))
        list.blockHardware(h264_1080, session(h264_1080))
        assertEquals(1, list.snapshot().size)
    }

    @Test
    fun `clear vacia la blocklist`() {
        val list = VideoDecoderSessionBlocklist()
        list.blockHardware(h264_1080, session(h264_1080))
        list.clear()
        assertNull(list.hardwareBlock(h264_1080))
        assertEquals(0, list.snapshot().size)
    }
}

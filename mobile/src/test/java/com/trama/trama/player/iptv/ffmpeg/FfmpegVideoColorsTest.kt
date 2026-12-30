package com.trama.trama.player.iptv.ffmpeg

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.decoder.ffmpeg.FfmpegVideoColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * V-4: [FfmpegVideoColors] solo TRADUCE los enums de color de FFmpeg (AVCOL_*) a [androidx.media3
 * .common.ColorInfo]. NO hace tone mapping, NO fuerza SDR. HDR (BT2020 / ST2084 / HLG / 10-bit)
 * debe quedar representado tal cual cuando FFmpeg lo produce.
 *
 * Constantes FFmpeg usadas (libavutil/pixfmt.h):
 *  - AVColorSpace: BT709=1, BT470BG=5, SMPTE170M=6, BT2020_NCL=9
 *  - AVColorTransfer: BT709=1, SMPTE170M=6, SMPTE2084(PQ)=16, ARIB_STD_B67(HLG)=18
 *  - AVColorRange: MPEG(limited)=1, JPEG(full)=2
 *  - AVColorPrimaries: BT709=1, BT2020=9
 */
class FfmpegVideoColorsTest {

    @Test
    fun `H264 SDR BT709 8-bit -- ColorInfo BT709 SDR limited`() {
        val ci = FfmpegVideoColors.build(
            /* avColorSpace= */ 1, /* avColorRange= */ 1, /* avColorTransfer= */ 1,
            /* avColorPrimaries= */ 1, /* bitDepth= */ 8,
        )!!
        assertEquals(C.COLOR_SPACE_BT709, ci.colorSpace)
        assertEquals(C.COLOR_TRANSFER_SDR, ci.colorTransfer)
        assertEquals(C.COLOR_RANGE_LIMITED, ci.colorRange)
    }

    @Test
    fun `HDR10 -- BT2020 + PQ + 10-bit se representa sin tone mapping`() {
        val ci = FfmpegVideoColors.build(
            /* space= */ 9, /* range= */ 1, /* transfer= */ 16, /* primaries= */ 9, /* bitDepth= */ 10,
        )!!
        assertEquals(C.COLOR_SPACE_BT2020, ci.colorSpace)
        assertEquals(C.COLOR_TRANSFER_ST2084, ci.colorTransfer)
        assertEquals(10, ci.lumaBitdepth)
        assertEquals(10, ci.chromaBitdepth)
    }

    @Test
    fun `HLG -- BT2020 + ARIB B67 se representa como HLG`() {
        val ci = FfmpegVideoColors.build(9, 1, 18, 9, 10)!!
        assertEquals(C.COLOR_SPACE_BT2020, ci.colorSpace)
        assertEquals(C.COLOR_TRANSFER_HLG, ci.colorTransfer)
    }

    @Test
    fun `todo unspecified y 8-bit -- null (sin info que aportar)`() {
        assertNull(FfmpegVideoColors.build(2, 0, 2, 2, 8))
    }

    @Test
    fun `space unspecified pero primaries BT2020 -- se deduce BT2020`() {
        assertEquals(
            C.COLOR_SPACE_BT2020,
            FfmpegVideoColors.mapColorSpace(/* avColorSpace= */ 2, /* avColorPrimaries= */ 9),
        )
    }

    @Test
    fun `rango de color -- MPEG limited, JPEG full`() {
        assertEquals(C.COLOR_RANGE_LIMITED, FfmpegVideoColors.mapColorRange(1))
        assertEquals(C.COLOR_RANGE_FULL, FfmpegVideoColors.mapColorRange(2))
        assertEquals(Format.NO_VALUE, FfmpegVideoColors.mapColorRange(0))
    }

    @Test
    fun `describe -- resumen legible para IPTV_VIDEO_DECODER`() {
        assertEquals(
            "space=BT2020 transfer=HLG range=LIMITED bitDepth=10",
            FfmpegVideoColors.describe(9, 1, 18, 9, 10),
        )
    }
}

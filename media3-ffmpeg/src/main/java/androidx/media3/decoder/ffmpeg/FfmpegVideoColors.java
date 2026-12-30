/*
 * FfmpegVideoColors — mapeo de la información de color de FFmpeg (AVCOL_*) a
 * androidx.media3.common.ColorInfo (Trama, V-4). Código propio, Apache-2.0.
 *
 * Solo TRADUCE. No hace tone mapping, no fuerza SDR, no inventa valores: un campo que FFmpeg
 * reporta como "unspecified" queda sin fijar (Format.NO_VALUE). HDR (BT2020 / ST2084 / HLG /
 * 10-12 bit) se representa tal cual cuando FFmpeg lo produce.
 */
package androidx.media3.decoder.ffmpeg;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;

/** Traduce la info de color de FFmpeg a {@link ColorInfo}. */
@UnstableApi
public final class FfmpegVideoColors {

  private FfmpegVideoColors() {}

  // libavutil/pixfmt.h — AVColorSpace
  private static final int AVCOL_SPC_BT709 = 1;
  private static final int AVCOL_SPC_BT470BG = 5;
  private static final int AVCOL_SPC_SMPTE170M = 6;
  private static final int AVCOL_SPC_SMPTE240M = 7;
  private static final int AVCOL_SPC_BT2020_NCL = 9;
  private static final int AVCOL_SPC_BT2020_CL = 10;
  // AVColorPrimaries (usado como fallback si el space es "unspecified")
  private static final int AVCOL_PRI_BT709 = 1;
  private static final int AVCOL_PRI_BT470BG = 5;
  private static final int AVCOL_PRI_SMPTE170M = 6;
  private static final int AVCOL_PRI_BT2020 = 9;
  // AVColorTransferCharacteristic
  private static final int AVCOL_TRC_BT709 = 1;
  private static final int AVCOL_TRC_SMPTE170M = 6;
  private static final int AVCOL_TRC_LINEAR = 8;
  private static final int AVCOL_TRC_BT2020_10 = 14;
  private static final int AVCOL_TRC_BT2020_12 = 15;
  private static final int AVCOL_TRC_SMPTE2084 = 16; // PQ
  private static final int AVCOL_TRC_ARIB_STD_B67 = 18; // HLG
  // AVColorRange
  private static final int AVCOL_RANGE_MPEG = 1; // limited
  private static final int AVCOL_RANGE_JPEG = 2; // full

  /**
   * Builds a {@link ColorInfo} from FFmpeg color enum values, or {@code null} if none of them
   * carry information.
   */
  @Nullable
  public static ColorInfo build(
      int avColorSpace, int avColorRange, int avColorTransfer, int avColorPrimaries, int bitDepth) {
    int space = mapColorSpace(avColorSpace, avColorPrimaries);
    int transfer = mapColorTransfer(avColorTransfer);
    int range = mapColorRange(avColorRange);

    boolean any =
        space != Format.NO_VALUE
            || transfer != Format.NO_VALUE
            || range != Format.NO_VALUE
            || bitDepth > 8;
    if (!any) {
      return null;
    }

    ColorInfo.Builder b = new ColorInfo.Builder();
    if (space != Format.NO_VALUE) {
      b.setColorSpace(space);
    }
    if (transfer != Format.NO_VALUE) {
      b.setColorTransfer(transfer);
    }
    if (range != Format.NO_VALUE) {
      b.setColorRange(range);
    }
    if (bitDepth > 0) {
      b.setLumaBitdepth(bitDepth);
      b.setChromaBitdepth(bitDepth);
    }
    return b.build();
  }

  /** Human-readable summary for the {@code IPTV_VIDEO_DECODER} diagnostic log. */
  public static String describe(
      int avColorSpace, int avColorRange, int avColorTransfer, int avColorPrimaries, int bitDepth) {
    return "space="
        + colorSpaceName(mapColorSpace(avColorSpace, avColorPrimaries))
        + " transfer="
        + colorTransferName(mapColorTransfer(avColorTransfer))
        + " range="
        + colorRangeName(mapColorRange(avColorRange))
        + " bitDepth="
        + bitDepth;
  }

  public static @C.ColorSpace int mapColorSpace(int avColorSpace, int avColorPrimaries) {
    switch (avColorSpace) {
      case AVCOL_SPC_BT709:
        return C.COLOR_SPACE_BT709;
      case AVCOL_SPC_BT470BG:
      case AVCOL_SPC_SMPTE170M:
      case AVCOL_SPC_SMPTE240M:
        return C.COLOR_SPACE_BT601;
      case AVCOL_SPC_BT2020_NCL:
      case AVCOL_SPC_BT2020_CL:
        return C.COLOR_SPACE_BT2020;
      default:
        // "unspecified": intenta deducir del primaries.
        switch (avColorPrimaries) {
          case AVCOL_PRI_BT709:
            return C.COLOR_SPACE_BT709;
          case AVCOL_PRI_BT470BG:
          case AVCOL_PRI_SMPTE170M:
            return C.COLOR_SPACE_BT601;
          case AVCOL_PRI_BT2020:
            return C.COLOR_SPACE_BT2020;
          default:
            return Format.NO_VALUE;
        }
    }
  }

  public static @C.ColorTransfer int mapColorTransfer(int avColorTransfer) {
    switch (avColorTransfer) {
      case AVCOL_TRC_BT709:
      case AVCOL_TRC_SMPTE170M:
      case AVCOL_TRC_BT2020_10:
      case AVCOL_TRC_BT2020_12:
        return C.COLOR_TRANSFER_SDR;
      case AVCOL_TRC_LINEAR:
        return C.COLOR_TRANSFER_LINEAR;
      case AVCOL_TRC_SMPTE2084:
        return C.COLOR_TRANSFER_ST2084;
      case AVCOL_TRC_ARIB_STD_B67:
        return C.COLOR_TRANSFER_HLG;
      default:
        return Format.NO_VALUE;
    }
  }

  public static @C.ColorRange int mapColorRange(int avColorRange) {
    switch (avColorRange) {
      case AVCOL_RANGE_MPEG:
        return C.COLOR_RANGE_LIMITED;
      case AVCOL_RANGE_JPEG:
        return C.COLOR_RANGE_FULL;
      default:
        return Format.NO_VALUE;
    }
  }

  private static String colorSpaceName(int v) {
    if (v == C.COLOR_SPACE_BT601) return "BT601";
    if (v == C.COLOR_SPACE_BT709) return "BT709";
    if (v == C.COLOR_SPACE_BT2020) return "BT2020";
    return "?";
  }

  private static String colorTransferName(int v) {
    if (v == C.COLOR_TRANSFER_SDR) return "SDR";
    if (v == C.COLOR_TRANSFER_LINEAR) return "LINEAR";
    if (v == C.COLOR_TRANSFER_ST2084) return "ST2084";
    if (v == C.COLOR_TRANSFER_HLG) return "HLG";
    return "?";
  }

  private static String colorRangeName(int v) {
    if (v == C.COLOR_RANGE_LIMITED) return "LIMITED";
    if (v == C.COLOR_RANGE_FULL) return "FULL";
    return "?";
  }
}

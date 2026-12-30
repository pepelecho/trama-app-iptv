/*
 * Copyright 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.trama.trama.player.iptv.avi;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Log;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.Util;
import androidx.media3.extractor.AacUtil;
import com.google.common.collect.ImmutableList;
import java.util.Arrays;

/**
 * Holds the {@link Format} information contained in an STRF chunk.
 *
 * <p>TRAMA: copia de {@code androidx.media3.extractor.avi.StreamFormatChunk} (Media3 1.11.0) con
 * estas diferencias respecto al original:
 *
 * <ul>
 *   <li>Audio {@code WAVE_FORMAT_EXTENSIBLE} (0xFFFE): el original descartaba la pista entera
 *       ("Ignoring track with unsupported format tag 65534"). Aquí se lee la estructura
 *       WAVEFORMATEXTENSIBLE y se resuelve el códec real a partir del GUID {@code SubFormat}, que
 *       es lo que hacen FFmpeg y LibVLC. Es la cabecera que generan la mayoría de remuxes a AVI
 *       con audio multicanal o AAC.
 *   <li>Más etiquetas de audio: MPEG capa 2 (0x50), variantes raw de AAC (0xA106, 0x1601,
 *       0x706D, 0x1610 con HEAACWAVEINFO), PCM en coma flotante (0x3) y GUIDs específicos de
 *       Dolby AC-3 / E-AC-3 / DTS / MPEG-2 Audio.
 *   <li>AAC sin datos de inicialización: se sintetiza un AudioSpecificConfig AAC-LC a partir de la
 *       tasa de muestreo y los canales en lugar de dejar que el decodificador falle sin csd-0.
 *   <li>Más FourCC de vídeo: HEVC (H265/HEVC/hvc1/hev1), aliases de H.264 (x264/h264) y mp4v.
 * </ul>
 */
/* package */ final class StreamFormatChunk implements AviChunk {
  private static final String TAG = "StreamFormatChunk";

  /** WAVE_FORMAT_EXTENSIBLE: el códec real va en el GUID SubFormat. */
  /* package */ static final int WAVE_FORMAT_EXTENSIBLE = 0xFFFE;

  /** Tamaño mínimo del bloque que sigue a {@code cbSize} en WAVEFORMATEXTENSIBLE. */
  private static final int WAVE_FORMAT_EXTENSIBLE_EXTRA_SIZE = 22;

  /** Tamaño de HEAACWAVEINFO (lo que precede al AudioSpecificConfig con la etiqueta 0x1610). */
  private static final int HEAAC_WAVE_INFO_SIZE = 12;

  /** Los 14 bytes finales del GUID base {@code XXXXXXXX-0000-0010-8000-00AA00389B71}. */
  private static final byte[] KSDATAFORMAT_SUBTYPE_BASE_TAIL = {
    0x00, 0x00, 0x10, 0x00, (byte) 0x80, 0x00, 0x00, (byte) 0xAA, 0x00, 0x38, (byte) 0x9B, 0x71
  };

  // GUIDs tal y como se almacenan en disco (Data1..Data3 en little-endian), igual que en FFmpeg.
  private static final byte[] GUID_DOLBY_AC3 = {
    0x2C, (byte) 0x80, 0x6D, (byte) 0xE0, 0x46, (byte) 0xDB, (byte) 0xCF, 0x11,
    (byte) 0xB4, (byte) 0xD1, 0x00, (byte) 0x80, 0x5F, 0x6C, (byte) 0xBB, (byte) 0xEA
  };
  private static final byte[] GUID_MPEG2_AUDIO = {
    0x2B, (byte) 0x80, 0x6D, (byte) 0xE0, 0x46, (byte) 0xDB, (byte) 0xCF, 0x11,
    (byte) 0xB4, (byte) 0xD1, 0x00, (byte) 0x80, 0x5F, 0x6C, (byte) 0xBB, (byte) 0xEA
  };
  private static final byte[] GUID_DTS = {
    0x33, (byte) 0x80, 0x6D, (byte) 0xE0, 0x46, (byte) 0xDB, (byte) 0xCF, 0x11,
    (byte) 0xB4, (byte) 0xD1, 0x00, (byte) 0x80, 0x5F, 0x6C, (byte) 0xBB, (byte) 0xEA
  };
  private static final byte[] GUID_DOLBY_EAC3 = {
    (byte) 0xAF, (byte) 0x87, (byte) 0xFB, (byte) 0xA7, 0x02, 0x2D, (byte) 0xFB, 0x42,
    (byte) 0xA4, (byte) 0xD4, 0x05, (byte) 0xCD, (byte) 0x93, (byte) 0x84, 0x3B, (byte) 0xDD
  };

  @Nullable
  public static AviChunk parseFrom(int trackType, ParsableByteArray body) {
    if (trackType == C.TRACK_TYPE_VIDEO) {
      return parseBitmapInfoHeader(body);
    } else if (trackType == C.TRACK_TYPE_AUDIO) {
      return parseWaveFormatEx(body);
    } else {
      Log.w(
          TAG,
          "Ignoring strf box for unsupported track type: " + Util.getTrackTypeString(trackType));
      return null;
    }
  }

  public final Format format;

  public StreamFormatChunk(Format format) {
    this.format = format;
  }

  @Override
  public int getType() {
    return ResilientAviExtractor.FOURCC_strf;
  }

  @Nullable
  private static AviChunk parseBitmapInfoHeader(ParsableByteArray body) {
    body.skipBytes(4); // biSize.
    int width = body.readLittleEndianInt();
    int height = body.readLittleEndianInt();
    body.skipBytes(4); // biPlanes (2 bytes), biBitCount (2 bytes).
    int compression = body.readLittleEndianInt();
    String mimeType = getMimeTypeFromCompression(compression);
    if (mimeType == null) {
      Log.w(TAG, "Ignoring track with unsupported compression " + compression);
      return null;
    }
    Format.Builder formatBuilder = new Format.Builder();
    formatBuilder.setWidth(width).setHeight(height).setSampleMimeType(mimeType);
    return new StreamFormatChunk(formatBuilder.build());
  }

  // Syntax defined by the WAVEFORMATEX / WAVEFORMATEXTENSIBLE structures. See
  // https://docs.microsoft.com/en-us/previous-versions/dd757713(v=vs.85) and
  // https://learn.microsoft.com/en-us/windows/win32/api/mmreg/ns-mmreg-waveformatextensible
  @Nullable
  private static AviChunk parseWaveFormatEx(ParsableByteArray body) {
    if (body.bytesLeft() < 16) {
      Log.w(TAG, "Ignoring audio track with truncated WAVEFORMATEX (" + body.bytesLeft() + " B)");
      return null;
    }
    int formatTag = body.readLittleEndianUnsignedShort();
    int channelCount = body.readLittleEndianUnsignedShort();
    int samplesPerSecond = body.readLittleEndianInt();
    body.skipBytes(6); // averageBytesPerSecond (4 bytes), nBlockAlign (2 bytes).
    int bitsPerSample = body.readLittleEndianUnsignedShort();
    int cbSize = body.bytesLeft() >= 2 ? body.readLittleEndianUnsignedShort() : 0;
    int extraBytes = Math.min(cbSize, body.bytesLeft());

    @Nullable String mimeType;
    boolean floatPcm = formatTag == 0x3;
    if (formatTag == WAVE_FORMAT_EXTENSIBLE) {
      if (extraBytes < WAVE_FORMAT_EXTENSIBLE_EXTRA_SIZE) {
        Log.w(TAG, "Ignoring WAVE_FORMAT_EXTENSIBLE track with truncated SubFormat (cbSize=" + cbSize + ")");
        return null;
      }
      body.skipBytes(6); // wValidBitsPerSample (2 bytes), dwChannelMask (4 bytes).
      byte[] subFormat = new byte[16];
      body.readBytes(subFormat, /* offset= */ 0, subFormat.length);
      extraBytes -= WAVE_FORMAT_EXTENSIBLE_EXTRA_SIZE;
      int subFormatTag = resolveSubFormatTag(subFormat);
      mimeType = subFormatTag != C.INDEX_UNSET ? getMimeTypeFromTag(subFormatTag) : getMimeTypeFromGuid(subFormat);
      floatPcm = subFormatTag == 0x3;
      if (mimeType == null) {
        Log.w(TAG, "Ignoring WAVE_FORMAT_EXTENSIBLE track with unsupported SubFormat " + toHex(subFormat));
        return null;
      }
      Log.i(TAG, "WAVE_FORMAT_EXTENSIBLE resolved to " + mimeType + " (subFormatTag=0x"
          + Integer.toHexString(subFormatTag) + ")");
      formatTag = subFormatTag != C.INDEX_UNSET ? subFormatTag : formatTag;
    } else {
      mimeType = getMimeTypeFromTag(formatTag);
      if (mimeType == null) {
        Log.w(TAG, "Ignoring track with unsupported format tag " + formatTag);
        return null;
      }
    }

    Format.Builder formatBuilder = new Format.Builder();
    formatBuilder
        .setSampleMimeType(mimeType)
        .setChannelCount(channelCount)
        .setSampleRate(samplesPerSecond);
    if (mimeType.equals(MimeTypes.AUDIO_RAW)) {
      int pcmEncoding = floatPcm && bitsPerSample == 32
          ? C.ENCODING_PCM_FLOAT
          : Util.getPcmEncoding(bitsPerSample);
      if (pcmEncoding == C.ENCODING_INVALID) {
        Log.w(TAG, "Ignoring PCM track with unsupported bit depth " + bitsPerSample);
        return null;
      }
      formatBuilder.setPcmEncoding(pcmEncoding);
    }
    if (mimeType.equals(MimeTypes.AUDIO_AAC)) {
      @Nullable byte[] codecData = readAacCodecData(body, formatTag, extraBytes);
      if (codecData == null && samplesPerSecond > 0 && channelCount > 0) {
        codecData = AacUtil.buildAacLcAudioSpecificConfig(samplesPerSecond, channelCount);
        Log.i(TAG, "AAC track without AudioSpecificConfig: synthesized AAC-LC config");
      }
      if (codecData != null) {
        formatBuilder.setInitializationData(ImmutableList.of(codecData));
      }
    }
    return new StreamFormatChunk(formatBuilder.build());
  }

  /**
   * Lee el AudioSpecificConfig que acompaña a una pista AAC, si lo hay. Con la etiqueta
   * WAVE_FORMAT_MPEG_HEAAC (0x1610) va precedido de HEAACWAVEINFO y solo es utilizable cuando el
   * payload es raw (wPayloadType == 0).
   */
  @Nullable
  private static byte[] readAacCodecData(ParsableByteArray body, int formatTag, int extraBytes) {
    if (extraBytes <= 0) {
      return null;
    }
    if (formatTag == 0x1610) {
      if (extraBytes <= HEAAC_WAVE_INFO_SIZE) {
        return null;
      }
      int payloadType = body.readLittleEndianUnsignedShort();
      body.skipBytes(HEAAC_WAVE_INFO_SIZE - 2);
      if (payloadType != 0) {
        Log.w(TAG, "HE-AAC track with framed payload type " + payloadType + "; decoding may fail");
        return null;
      }
      extraBytes -= HEAAC_WAVE_INFO_SIZE;
    }
    byte[] codecData = new byte[extraBytes];
    body.readBytes(codecData, /* offset= */ 0, codecData.length);
    return codecData;
  }

  /**
   * Devuelve la etiqueta de formato embebida en un GUID derivado de {@code KSDATAFORMAT_SUBTYPE},
   * o {@link C#INDEX_UNSET} si el GUID no sigue ese patrón.
   */
  /* package */ static int resolveSubFormatTag(byte[] subFormat) {
    for (int i = 0; i < KSDATAFORMAT_SUBTYPE_BASE_TAIL.length; i++) {
      if (subFormat[4 + i] != KSDATAFORMAT_SUBTYPE_BASE_TAIL[i]) {
        return C.INDEX_UNSET;
      }
    }
    // Data1 en little-endian; la etiqueta ocupa los 16 bits bajos.
    if (subFormat[2] != 0 || subFormat[3] != 0) {
      return C.INDEX_UNSET;
    }
    return (subFormat[0] & 0xFF) | ((subFormat[1] & 0xFF) << 8);
  }

  @Nullable
  private static String getMimeTypeFromGuid(byte[] subFormat) {
    if (Arrays.equals(subFormat, GUID_DOLBY_AC3)) {
      return MimeTypes.AUDIO_AC3;
    } else if (Arrays.equals(subFormat, GUID_DOLBY_EAC3)) {
      return MimeTypes.AUDIO_E_AC3;
    } else if (Arrays.equals(subFormat, GUID_DTS)) {
      return MimeTypes.AUDIO_DTS;
    } else if (Arrays.equals(subFormat, GUID_MPEG2_AUDIO)) {
      return MimeTypes.AUDIO_MPEG_L2;
    }
    return null;
  }

  @Nullable
  /* package */ static String getMimeTypeFromTag(int tag) {
    switch (tag) {
      case 0x1: // WAVE_FORMAT_PCM
      case 0x3: // WAVE_FORMAT_IEEE_FLOAT
        return MimeTypes.AUDIO_RAW;
      case 0x50: // WAVE_FORMAT_MPEG (capas 1/2)
        return MimeTypes.AUDIO_MPEG_L2;
      case 0x55: // WAVE_FORMAT_MPEGLAYER3
        return MimeTypes.AUDIO_MPEG;
      case 0xff: // WAVE_FORMAT_AAC
      case 0x1601: // WAVE_FORMAT_RAW_AAC1
      case 0x1610: // WAVE_FORMAT_MPEG_HEAAC
      case 0x706d: // WAVE_FORMAT_NOKIA_MPEG_RAW_AAC
      case 0xa106: // WAVE_FORMAT_MPEG4_AAC
        return MimeTypes.AUDIO_AAC;
      case 0x2000: // WAVE_FORMAT_DVM - AC3
        return MimeTypes.AUDIO_AC3;
      case 0x2001: // WAVE_FORMAT_DTS2
        return MimeTypes.AUDIO_DTS;
      default:
        return null;
    }
  }

  @Nullable
  private static String getMimeTypeFromCompression(int compression) {
    switch (compression) {
      case 0x3234504d: // MP42
        return MimeTypes.VIDEO_MP42;
      case 0x3334504d: // MP43
        return MimeTypes.VIDEO_MP43;
      case 0x34363248: // H264
      case 0x34363268: // h264
      case 0x34363258: // X264
      case 0x34363278: // x264
      case 0x31637661: // avc1
      case 0x31435641: // AVC1
        return MimeTypes.VIDEO_H264;
      case 0x35363248: // H265
      case 0x35363268: // h265
      case 0x43564548: // HEVC
      case 0x63766568: // hevc
      case 0x31637668: // hvc1
      case 0x31435648: // HVC1
      case 0x31766568: // hev1
      case 0x31564548: // HEV1
        return MimeTypes.VIDEO_H265;
      case 0x44495633: // 3VID
      case 0x78766964: // divx
      case 0x58564944: // DIVX
      case 0x30355844: // DX50
      case 0x34504d46: // FMP4
      case 0x64697678: // xvid
      case 0x44495658: // XVID
      case 0x7634706d: // mp4v
      case 0x5634504d: // MP4V
        return MimeTypes.VIDEO_MP4V;
      case 0x47504a4d: // MJPG
      case 0x67706a6d: // mjpg
        return MimeTypes.VIDEO_MJPEG;
      default:
        return null;
    }
  }

  private static String toHex(byte[] bytes) {
    StringBuilder sb = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) {
      sb.append(String.format("%02x", b & 0xFF));
    }
    return sb.toString();
  }
}

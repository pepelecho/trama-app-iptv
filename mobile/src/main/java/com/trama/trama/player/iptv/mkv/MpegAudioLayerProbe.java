package com.trama.trama.player.iptv.mkv;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.extractor.MpegAudioUtil;

/**
 * TRAMA: comprueba la capa MPEG real de una pista de audio a partir de la cabecera de su primer
 * paquete, en lugar de fiarse de la etiqueta del contenedor.
 *
 * <p>Muchos remuxes IPTV de capturas DVB (audio MPEG-1 capa 2) etiquetan la pista como
 * {@code A_MPEG/L3}. Media3 abre entonces el decodificador MP3 de Android, que solo entiende
 * capa 3, y este falla con {@code C2_CORRUPTED} en el primer paquete. FFmpeg y LibVLC leen la
 * cabecera y decodifican lo que hay de verdad; aquí hacemos lo mismo corrigiendo el MIME antes de
 * que el reproductor elija el decodificador.
 */
public final class MpegAudioLayerProbe {

  /** Bytes de cabecera necesarios para decidir la capa. */
  public static final int HEADER_SIZE = 4;

  private MpegAudioLayerProbe() {}

  /** Devuelve true si {@code mimeType} es una de las tres capas MPEG audio. */
  public static boolean isMpegAudio(@Nullable String mimeType) {
    return MimeTypes.AUDIO_MPEG.equals(mimeType)
        || MimeTypes.AUDIO_MPEG_L1.equals(mimeType)
        || MimeTypes.AUDIO_MPEG_L2.equals(mimeType);
  }

  /**
   * Interpreta los 4 primeros bytes de un paquete MPEG audio.
   *
   * @return la cabecera parseada, o null si los bytes no forman una cabecera MPEG audio válida.
   */
  @Nullable
  public static MpegAudioUtil.Header parseHeader(byte[] data, int offset) {
    int headerData =
        ((data[offset] & 0xFF) << 24)
            | ((data[offset + 1] & 0xFF) << 16)
            | ((data[offset + 2] & 0xFF) << 8)
            | (data[offset + 3] & 0xFF);
    MpegAudioUtil.Header header = new MpegAudioUtil.Header();
    return header.setForHeaderData(headerData) && header.mimeType != null ? header : null;
  }

  /**
   * Devuelve el formato corregido según la cabecera real, o null si la etiqueta ya era correcta o
   * la cabecera no es válida.
   */
  @Nullable
  public static Format correctedFormat(Format labeled, byte[] data, int offset) {
    MpegAudioUtil.Header header = parseHeader(data, offset);
    if (header == null) {
      return null;
    }
    String realMimeType = header.mimeType;
    boolean mimeChanged = !realMimeType.equals(labeled.sampleMimeType);
    boolean rateChanged = header.sampleRate > 0 && header.sampleRate != labeled.sampleRate;
    boolean channelsChanged = header.channels > 0 && header.channels != labeled.channelCount;
    if (!mimeChanged && !rateChanged && !channelsChanged) {
      return null;
    }
    Format.Builder builder = labeled.buildUpon().setSampleMimeType(realMimeType);
    if (header.sampleRate > 0) {
      builder.setSampleRate(header.sampleRate);
    }
    if (header.channels > 0) {
      builder.setChannelCount(header.channels);
    }
    if (mimeChanged) {
      // El codecs= heredado de la etiqueta ya no describe la pista.
      builder.setCodecs(null);
    }
    return builder.build();
  }
}

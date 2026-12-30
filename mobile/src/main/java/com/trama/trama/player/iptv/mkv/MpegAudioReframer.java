package com.trama.trama.player.iptv.mkv;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.util.Log;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.MpegAudioUtil;
import androidx.media3.extractor.TrackOutput;
import java.io.IOException;
import java.util.ArrayDeque;

/**
 * TRAMA: reconstruye tramas MPEG audio (capas 1/2/3) a partir de los bloques de un MKV, por
 * sincronía, antes de entregarlas al decodificador.
 *
 * <p>Media3 asume que cada bloque Matroska contiene exactamente una trama. Los remuxes perezosos de
 * TS a MKV meten en cada bloque la carga de un paquete PES, de modo que las tramas quedan partidas
 * entre bloques y ni MediaCodec ni FFmpeg las aceptan ("Invalid data found when processing
 * input"). VLC lo tolera porque pasa el audio por su empaquetador {@code mpga}; esta clase hace lo
 * mismo: acumula los bytes, busca cabeceras válidas (confirmadas por la siguiente cabecera cuando
 * hay datos), descarta la basura intermedia y emite una muestra por trama con su propia marca de
 * tiempo, derivada del bloque en que empieza la trama y de la duración de cada trama.
 *
 * <p>Uso desde el extractor: {@link #startSample} por cada bloque (o lace) con sus bytes y
 * {@link #sampleMetadata} cuando el extractor confirma ese bloque con su marca de tiempo, en el
 * mismo orden. {@link #reset} tras un salto.
 */
/* package */ final class MpegAudioReframer {

  private static final String TAG = "MpegAudioReframer";

  /** Bytes sin sincronía acumulados a partir de los cuales se vacía el búfer (flujo irrecuperable). */
  private static final int MAX_BUFFER_BYTES = 1 << 20;

  /** Desvío entre el reloj de tramas y la marca del bloque a partir del cual se resincroniza. */
  private static final long MAX_DRIFT_US = 150_000L;

  /** Cada cuántos bytes descartados se avisa en el log. */
  private static final int DISCARD_LOG_STEP = 64 * 1024;

  private byte[] data = new byte[16 * 1024];
  /** Bytes válidos en {@link #data}. */
  private int limit;
  /** Primer byte aún no emitido. */
  private int scanPos;
  /** Fin de la zona con marca de tiempo asignada (bloques ya confirmados). */
  private int committedEnd;
  /** Regiones [inicio, fin) de bloques leídos pero aún sin confirmar, en orden. */
  private final ArrayDeque<int[]> pendingBlocks = new ArrayDeque<>();

  private long nextTimeUs = C.TIME_UNSET;
  private long discardedBytes;
  private long discardedBytesLogged;
  private int framesEmitted;

  private final MpegAudioUtil.Header header = new MpegAudioUtil.Header();
  private final MpegAudioUtil.Header nextHeader = new MpegAudioUtil.Header();
  private final ParsableByteArray outArray = new ParsableByteArray();

  /** Lee los {@code size} bytes de un bloque desde la entrada y los acumula. */
  public void startSample(ExtractorInput input, int size) throws IOException {
    ensureCapacity(limit + size);
    input.readFully(data, limit, size);
    pendingBlocks.add(new int[] {limit, limit + size});
    limit += size;
  }

  /** Acumula bytes ya leídos (para pruebas y para entradas que no son {@link ExtractorInput}). */
  /* package */ void append(byte[] bytes, int offset, int size) {
    ensureCapacity(limit + size);
    System.arraycopy(bytes, offset, data, limit, size);
    pendingBlocks.add(new int[] {limit, limit + size});
    limit += size;
  }

  /**
   * Confirma el bloque más antiguo pendiente con su marca de tiempo y emite las tramas completas
   * disponibles.
   */
  public void sampleMetadata(TrackOutput output, long timeUs) {
    @Nullable int[] block = pendingBlocks.poll();
    if (block == null) {
      return;
    }
    boolean cleanBoundary = block[0] == scanPos;
    if (nextTimeUs == C.TIME_UNSET
        || cleanBoundary
        || Math.abs(nextTimeUs - timeUs) > MAX_DRIFT_US) {
      nextTimeUs = timeUs;
    }
    committedEnd = block[1];
    emitFrames(output);
  }

  /** Vacía el estado tras un salto. */
  public void reset() {
    limit = 0;
    scanPos = 0;
    committedEnd = 0;
    pendingBlocks.clear();
    nextTimeUs = C.TIME_UNSET;
  }

  /** Datos acumulados (para inspeccionar la primera cabecera). */
  /* package */ byte[] data() {
    return data;
  }

  /**
   * Devuelve el desplazamiento de la primera cabecera MPEG audio plausible en los datos acumulados,
   * o -1 si no hay ninguna.
   */
  public int findFirstHeaderOffset() {
    for (int pos = scanPos; pos + MpegAudioLayerProbe.HEADER_SIZE <= limit; pos++) {
      if (isValidFrameAt(pos, limit, /* requireNextHeaderIfAvailable= */ true)) {
        return pos;
      }
    }
    return -1;
  }

  // ---------------------------------------------------------------------------------------------

  private void emitFrames(TrackOutput output) {
    while (committedEnd - scanPos >= MpegAudioLayerProbe.HEADER_SIZE) {
      if (!header.setForHeaderData(readHeaderData(scanPos)) || header.frameSize <= 0) {
        skipByte();
        continue;
      }
      int frameSize = header.frameSize;
      if (scanPos + frameSize > committedEnd) {
        // Trama incompleta o sin marca de tiempo todavía: esperar al siguiente bloque.
        break;
      }
      int nextPos = scanPos + frameSize;
      if (nextPos + MpegAudioLayerProbe.HEADER_SIZE <= limit
          && !isPlausibleNextHeader(readHeaderData(nextPos))) {
        // Falso sincronismo: la siguiente cabecera no encaja.
        skipByte();
        continue;
      }
      outArray.reset(data, limit);
      outArray.setPosition(scanPos);
      output.sampleData(outArray, frameSize);
      output.sampleMetadata(nextTimeUs, C.BUFFER_FLAG_KEY_FRAME, frameSize, /* offset= */ 0, null);
      framesEmitted++;
      nextTimeUs += (long) header.samplesPerFrame * C.MICROS_PER_SECOND / header.sampleRate;
      scanPos = nextPos;
    }
    compact();
  }

  private boolean isValidFrameAt(int pos, int end, boolean requireNextHeaderIfAvailable) {
    if (!header.setForHeaderData(readHeaderData(pos)) || header.frameSize <= 0) {
      return false;
    }
    int nextPos = pos + header.frameSize;
    if (requireNextHeaderIfAvailable && nextPos + MpegAudioLayerProbe.HEADER_SIZE <= end) {
      return isPlausibleNextHeader(readHeaderData(nextPos));
    }
    return true;
  }

  private boolean isPlausibleNextHeader(int headerData) {
    return nextHeader.setForHeaderData(headerData)
        && nextHeader.sampleRate == header.sampleRate
        && nextHeader.version == header.version
        && nextHeader.mimeType != null
        && nextHeader.mimeType.equals(header.mimeType);
  }

  private int readHeaderData(int pos) {
    return ((data[pos] & 0xFF) << 24)
        | ((data[pos + 1] & 0xFF) << 16)
        | ((data[pos + 2] & 0xFF) << 8)
        | (data[pos + 3] & 0xFF);
  }

  private void skipByte() {
    scanPos++;
    discardedBytes++;
    if (discardedBytes - discardedBytesLogged >= DISCARD_LOG_STEP) {
      discardedBytesLogged = discardedBytes;
      Log.w(TAG, "MPEG audio: " + (discardedBytes / 1024) + " KB descartados sin sincronía ("
          + framesEmitted + " tramas emitidas)");
    }
  }

  private void compact() {
    if (scanPos == 0) {
      if (limit > MAX_BUFFER_BYTES) {
        Log.w(TAG, "MPEG audio: " + (limit / 1024) + " KB sin ninguna trama válida; se vacía el búfer");
        reset();
      }
      return;
    }
    int remaining = limit - scanPos;
    System.arraycopy(data, scanPos, data, 0, remaining);
    for (int[] block : pendingBlocks) {
      block[0] -= scanPos;
      block[1] -= scanPos;
    }
    committedEnd -= scanPos;
    limit = remaining;
    scanPos = 0;
  }

  private void ensureCapacity(int required) {
    if (data.length < required) {
      data = java.util.Arrays.copyOf(data, Math.max(required, data.length * 2));
    }
  }
}

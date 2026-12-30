/*
 * Copyright (C) 2016 The Android Open Source Project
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
package com.trama.trama.player.iptv.mkv;

import static com.google.common.base.Preconditions.checkNotNull;
import static java.lang.annotation.ElementType.TYPE_USE;

import androidx.annotation.IntDef;
import androidx.media3.common.C;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.Log;
import androidx.media3.extractor.ExtractorInput;
import java.io.EOFException;
import java.io.IOException;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.ArrayDeque;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.checkerframework.checker.nullness.qual.RequiresNonNull;

/**
 * Default implementation of {@link EbmlReader}.
 *
 * <p><b>TRAMA (2026-10-03)</b> — copia de {@code androidx.media3.extractor.mkv.DefaultEbmlReader}
 * (Media3 1.11.0, Apache-2.0) con <b>resincronización</b> al estilo del demuxer Matroska de FFmpeg:
 *
 * <ul>
 *   <li>Un ID o un tamaño de elemento con primer byte {@code 0x00} (relleno de ceros, índice
 *       truncado, remux mal cerrado) ya no lanza {@code IllegalStateException} (fatal en Media3,
 *       sin reintento): se busca hacia delante el siguiente elemento de nivel 1 y se continúa.
 *   <li>Un elemento desconocido con un tamaño implausible (más allá del final del fichero o
 *       absurdo) tampoco se salta a ciegas: se resincroniza.
 *   <li>{@link #requestResync()} permite al extractor caer en una posición cualquiera del fichero
 *       (salto estimado sin Cues) y engancharse al siguiente clúster.
 *   <li>Al resincronizar se cierran (con {@code endMasterElement}) los elementos maestros que
 *       quedaron a medias, para que el extractor construya el índice con los CuePoints que haya
 *       leído y no se quede esperando un final que nunca llega. Si la búsqueda alcanza el final de
 *       la entrada, se cierran todos y se devuelve fin de entrada en vez de lanzar.
 * </ul>
 */
/* package */ final class DefaultEbmlReader implements EbmlReader {

  @Documented
  @Retention(RetentionPolicy.SOURCE)
  @Target(TYPE_USE)
  @IntDef({ELEMENT_STATE_READ_ID, ELEMENT_STATE_READ_CONTENT_SIZE, ELEMENT_STATE_READ_CONTENT})
  private @interface ElementState {}

  private static final String TAG = "TramaEbmlReader";

  private static final int ELEMENT_STATE_READ_ID = 0;
  private static final int ELEMENT_STATE_READ_CONTENT_SIZE = 1;
  private static final int ELEMENT_STATE_READ_CONTENT = 2;

  private static final int MAX_ID_BYTES = 4;
  private static final int MAX_LENGTH_BYTES = 8;

  private static final int MAX_INTEGER_ELEMENT_SIZE_BYTES = 8;
  private static final int VALID_FLOAT32_ELEMENT_SIZE_BYTES = 4;
  private static final int VALID_FLOAT64_ELEMENT_SIZE_BYTES = 8;

  /** TRAMA: el elemento Segment (nivel 0) es el único que se conserva en la pila al resincronizar. */
  private static final int ID_SEGMENT = 0x18538067;

  /** TRAMA: tamaño del bloque que se inspecciona de una vez al buscar un elemento de nivel 1. */
  private static final int RESYNC_SCAN_CHUNK_BYTES = 16 * 1024;

  /** TRAMA: un elemento de nivel 1 que declare más que esto se considera corrupto (salvo Cluster
   *  de tamaño desconocido, ver {@link #isUnknownSize}). */
  private static final long MAX_PLAUSIBLE_LEVEL1_SIZE_BYTES = 1L << 30; // 1 GB

  /** TRAMA: un elemento desconocido más grande que esto no se salta, se resincroniza. */
  private static final long MAX_PLAUSIBLE_UNKNOWN_SIZE_BYTES = 256L * 1024 * 1024;

  /** TRAMA: cuántos avisos de resincronización se escriben en el log antes de espaciarlos. */
  private static final int RESYNC_LOG_VERBOSE_COUNT = 5;

  /** TRAMA: cada cuántos bytes escaneados sin éxito se informa del progreso en el log. */
  private static final long RESYNC_PROGRESS_LOG_BYTES = 16L * 1024 * 1024;

  /**
   * TRAMA: distancia máxima que se escanea buscando un elemento de nivel 1. Un clúster MKV ocupa
   * como mucho unos pocos MB; si en todo esto no aparece ninguno, el fichero está roto (relleno
   * de ceros, volcado abortado) a partir de aquí y seguir leyendo a ciegas solo consume red y deja
   * al usuario esperando sin fin. Se falla con un ParserException claro.
   */
  private static final long MAX_RESYNC_SCAN_BYTES = 256L * 1024 * 1024;

  private final byte[] scratch;
  private final byte[] scanBuffer;
  private final ArrayDeque<MasterElement> masterElementsStack;
  private final VarintReader varintReader;

  private @MonotonicNonNull EbmlProcessor processor;
  private @ElementState int elementState;
  private int elementId;
  private long elementContentSize;

  // TRAMA
  private boolean resyncPending;
  private int resyncCount;

  public DefaultEbmlReader() {
    scratch = new byte[8];
    scanBuffer = new byte[RESYNC_SCAN_CHUNK_BYTES];
    masterElementsStack = new ArrayDeque<>();
    varintReader = new VarintReader();
  }

  @Override
  public void init(EbmlProcessor processor) {
    this.processor = processor;
  }

  @Override
  public void reset() {
    elementState = ELEMENT_STATE_READ_ID;
    masterElementsStack.clear();
    varintReader.reset();
    resyncPending = false;
  }

  @Override
  public void requestResync() {
    elementState = ELEMENT_STATE_READ_ID;
    varintReader.reset();
    resyncPending = true;
  }

  @Override
  public boolean read(ExtractorInput input) throws IOException {
    checkNotNull(processor);
    while (true) {
      MasterElement head = masterElementsStack.peek();
      if (head != null && input.getPosition() >= head.elementEndPosition) {
        processor.endMasterElement(masterElementsStack.pop().elementId);
        return true;
      }

      if (elementState == ELEMENT_STATE_READ_ID) {
        long result;
        if (resyncPending) {
          resyncPending = false;
          result = resyncToNextLevel1Element(input, "salto a posición no alineada");
        } else {
          result =
              varintReader.readUnsignedVarint(
                  input, true, false, MAX_ID_BYTES, /* throwOnInvalidLengthMask= */ false);
          if (result == C.RESULT_MAX_LENGTH_EXCEEDED
              || result == VarintReader.RESULT_INVALID_LENGTH_MASK) {
            result = resyncToNextLevel1Element(input, "ID de elemento inválido");
          }
        }
        if (result == C.RESULT_END_OF_INPUT) {
          return false;
        }
        // Element IDs are at most 4 bytes, so we can cast to integers.
        elementId = (int) result;
        elementState = ELEMENT_STATE_READ_CONTENT_SIZE;
      }

      if (elementState == ELEMENT_STATE_READ_CONTENT_SIZE) {
        long size =
            varintReader.readUnsignedVarint(
                input, false, true, MAX_LENGTH_BYTES, /* throwOnInvalidLengthMask= */ false);
        if (size == C.RESULT_MAX_LENGTH_EXCEEDED
            || size == VarintReader.RESULT_INVALID_LENGTH_MASK) {
          // TRAMA: tamaño corrupto -> el elemento no es de fiar; resincronizar.
          elementState = ELEMENT_STATE_READ_ID;
          resyncPending = true;
          logResync("tamaño inválido del elemento 0x" + Integer.toHexString(elementId), input.getPosition());
          continue;
        }
        elementContentSize = size;
        elementState = ELEMENT_STATE_READ_CONTENT;
      }

      @EbmlProcessor.ElementType int type = processor.getElementType(elementId);
      switch (type) {
        case EbmlProcessor.ELEMENT_TYPE_MASTER:
          long elementContentPosition = input.getPosition();
          long elementEndPosition = elementContentPosition + elementContentSize;
          masterElementsStack.push(new MasterElement(elementId, elementEndPosition));
          processor.startMasterElement(elementId, elementContentPosition, elementContentSize);
          elementState = ELEMENT_STATE_READ_ID;
          return true;
        case EbmlProcessor.ELEMENT_TYPE_UNSIGNED_INT:
          if (elementContentSize > MAX_INTEGER_ELEMENT_SIZE_BYTES) {
            throw ParserException.createForMalformedContainer(
                "Invalid integer size: " + elementContentSize, /* cause= */ null);
          }
          processor.integerElement(elementId, readInteger(input, (int) elementContentSize));
          elementState = ELEMENT_STATE_READ_ID;
          return true;
        case EbmlProcessor.ELEMENT_TYPE_FLOAT:
          if (elementContentSize != VALID_FLOAT32_ELEMENT_SIZE_BYTES
              && elementContentSize != VALID_FLOAT64_ELEMENT_SIZE_BYTES) {
            throw ParserException.createForMalformedContainer(
                "Invalid float size: " + elementContentSize, /* cause= */ null);
          }
          processor.floatElement(elementId, readFloat(input, (int) elementContentSize));
          elementState = ELEMENT_STATE_READ_ID;
          return true;
        case EbmlProcessor.ELEMENT_TYPE_STRING:
          if (elementContentSize > Integer.MAX_VALUE) {
            throw ParserException.createForMalformedContainer(
                "String element size: " + elementContentSize, /* cause= */ null);
          }
          processor.stringElement(elementId, readString(input, (int) elementContentSize));
          elementState = ELEMENT_STATE_READ_ID;
          return true;
        case EbmlProcessor.ELEMENT_TYPE_BINARY:
          processor.binaryElement(elementId, (int) elementContentSize, input);
          elementState = ELEMENT_STATE_READ_ID;
          return true;
        case EbmlProcessor.ELEMENT_TYPE_UNKNOWN:
          if (isImplausibleSkip(input, elementContentSize)) {
            // TRAMA: un "elemento desconocido" con un tamaño absurdo es casi siempre basura leída
            // como cabecera; saltarlo a ciegas acababa en EOFException (fatal). Resincronizar.
            elementState = ELEMENT_STATE_READ_ID;
            resyncPending = true;
            logResync(
                "elemento desconocido 0x" + Integer.toHexString(elementId)
                    + " con tamaño implausible " + elementContentSize,
                input.getPosition());
            continue;
          }
          input.skipFully((int) elementContentSize);
          elementState = ELEMENT_STATE_READ_ID;
          break;
        default:
          throw ParserException.createForMalformedContainer(
              "Invalid element type " + type, /* cause= */ null);
      }
    }
  }

  /**
   * TRAMA: busca hacia delante el siguiente elemento de nivel 1 cuyo tamaño también sea plausible
   * (reduce los falsos positivos de un ID que aparezca por azar dentro de datos de vídeo). Se
   * inspecciona la entrada por bloques, no byte a byte. Al encontrarlo, se cierran los elementos
   * maestros que quedaron a medias (todos menos Segment) y se devuelve el ID, ya consumido de la
   * entrada. Si se llega al final de la entrada, se cierran todos y se devuelve {@link
   * C#RESULT_END_OF_INPUT}.
   */
  @RequiresNonNull("processor")
  private long resyncToNextLevel1Element(ExtractorInput input, String reason) throws IOException {
    long startPosition = input.getPosition();
    logResync(reason, startPosition);
    input.resetPeekPosition();
    long nextProgressLogAt = RESYNC_PROGRESS_LOG_BYTES;
    try {
      while (true) {
        long scanned = input.getPosition() - startPosition;
        if (scanned >= nextProgressLogAt) {
          Log.w(TAG, "Resincronización: " + (scanned >> 20) + " MB escaneados desde " + startPosition + " sin ningún elemento de nivel 1");
          nextProgressLogAt += RESYNC_PROGRESS_LOG_BYTES;
        }
        if (scanned >= MAX_RESYNC_SCAN_BYTES) {
          throw ParserException.createForMalformedContainer(
              "Sin ningún clúster válido en " + (scanned >> 20) + " MB desde la posición " + startPosition
                  + ": el fichero está dañado a partir de aquí",
              /* cause= */ null);
        }
        int available = peekChunk(input);
        if (available < MAX_ID_BYTES) {
          throw new EOFException();
        }
        // Se dejan sin evaluar los últimos bytes del bloque: un ID (4) + un tamaño (hasta 8)
        // tienen que caber enteros; el siguiente bloque empieza ahí.
        int scanLimit = Math.max(0, available - (MAX_ID_BYTES + MAX_LENGTH_BYTES));
        if (scanLimit == 0 && available >= MAX_ID_BYTES) {
          scanLimit = available - MAX_ID_BYTES + 1; // cola del fichero: sin margen para el tamaño
        }
        for (int i = 0; i < scanLimit; i++) {
          int varintLength = VarintReader.parseUnsignedVarintLength(scanBuffer[i] & 0xFF);
          if (varintLength == C.LENGTH_UNSET || varintLength > MAX_ID_BYTES) {
            continue;
          }
          long potentialId = assembleAt(i, varintLength, /* removeLengthMask= */ false);
          if (!processor.isLevel1Element((int) potentialId)) {
            continue;
          }
          if (!isPlausibleLevel1Size(input, startPosition, i, varintLength, available)) {
            continue;
          }
          // Encontrado: consumir hasta el ID inclusive.
          input.resetPeekPosition();
          input.skipFully(i + varintLength);
          popStaleMasterElements(/* keepSegment= */ true);
          resyncCount++;
          if (resyncCount <= RESYNC_LOG_VERBOSE_COUNT || resyncCount % 100 == 0) {
            Log.w(
                TAG,
                "Resincronizado en 0x" + Long.toHexString(potentialId)
                    + " tras saltar " + (i) + " bytes desde " + startPosition
                    + " (resync #" + resyncCount + ")");
          }
          return potentialId;
        }
        // Nada en este bloque: consumirlo entero (menos el margen) y seguir.
        input.resetPeekPosition();
        input.skipFully(Math.max(1, scanLimit));
      }
    } catch (EOFException e) {
      Log.w(TAG, "Fin de entrada buscando el siguiente elemento de nivel 1 desde " + startPosition);
      input.resetPeekPosition();
      popStaleMasterElements(/* keepSegment= */ false);
      return C.RESULT_END_OF_INPUT;
    }
  }

  /** Llena {@link #scanBuffer} desde la posición de lectura actual; devuelve cuántos bytes hay. */
  private int peekChunk(ExtractorInput input) throws IOException {
    input.resetPeekPosition();
    long length = input.getLength();
    int want = scanBuffer.length;
    if (length != C.LENGTH_UNSET) {
      long remaining = length - input.getPosition();
      if (remaining <= 0) {
        return 0;
      }
      want = (int) Math.min(want, remaining);
    }
    int read = 0;
    while (read < want) {
      int n = input.peek(scanBuffer, read, want - read);
      if (n == C.RESULT_END_OF_INPUT) {
        break;
      }
      read += n;
    }
    return read;
  }

  private long assembleAt(int offset, int varintLength, boolean removeLengthMask) {
    System.arraycopy(scanBuffer, offset, scratch, 0, varintLength);
    return VarintReader.assembleVarint(scratch, varintLength, removeLengthMask);
  }

  /**
   * El varint de tamaño que sigue al ID candidato tiene que ser válido y plausible. Un Cluster de
   * "tamaño desconocido" (todos los bits a 1, EBML para streaming) se acepta.
   */
  private boolean isPlausibleLevel1Size(
      ExtractorInput input, long startPosition, int idOffset, int idLength, int available) {
    int sizeOffset = idOffset + idLength;
    if (sizeOffset >= available) {
      return true; // sin datos para comprobar (cola del fichero): se acepta
    }
    int sizeLength = VarintReader.parseUnsignedVarintLength(scanBuffer[sizeOffset] & 0xFF);
    if (sizeLength == C.LENGTH_UNSET || sizeLength > MAX_LENGTH_BYTES) {
      return false;
    }
    if (sizeOffset + sizeLength > available) {
      return true;
    }
    long size = assembleAt(sizeOffset, sizeLength, /* removeLengthMask= */ true);
    if (isUnknownSize(size, sizeLength)) {
      return true;
    }
    if (size > MAX_PLAUSIBLE_LEVEL1_SIZE_BYTES) {
      return false;
    }
    long length = input.getLength();
    if (length != C.LENGTH_UNSET) {
      long contentStart = startPosition + idOffset + idLength + sizeLength;
      // Margen: ficheros truncados declaran clústeres que acaban más allá del final; se tolera
      // hasta un clúster "grande" de exceso, no gigabytes.
      if (contentStart + size > length + MAX_PLAUSIBLE_UNKNOWN_SIZE_BYTES) {
        return false;
      }
    }
    return true;
  }

  /** EBML: todos los bits de datos a 1 = tamaño desconocido. */
  private static boolean isUnknownSize(long size, int sizeLength) {
    long allOnes = (1L << (7 * sizeLength)) - 1;
    return size == allOnes;
  }

  private static boolean isImplausibleSkip(ExtractorInput input, long size) {
    if (size < 0 || size > MAX_PLAUSIBLE_UNKNOWN_SIZE_BYTES) {
      return true;
    }
    long length = input.getLength();
    return length != C.LENGTH_UNSET && input.getPosition() + size > length;
  }

  /** Cierra los elementos maestros a medias. Un fallo del procesador al cerrar uno no aborta. */
  @RequiresNonNull("processor")
  private void popStaleMasterElements(boolean keepSegment) {
    while (!masterElementsStack.isEmpty()) {
      MasterElement head = masterElementsStack.peek();
      if (keepSegment && head.elementId == ID_SEGMENT) {
        return;
      }
      masterElementsStack.pop();
      try {
        processor.endMasterElement(head.elementId);
      } catch (ParserException e) {
        Log.w(TAG, "endMasterElement(0x" + Integer.toHexString(head.elementId) + ") tras resync: " + e.getMessage());
      }
    }
  }

  private void logResync(String reason, long position) {
    if (resyncCount < RESYNC_LOG_VERBOSE_COUNT) {
      Log.w(TAG, "Datos EBML inválidos en " + position + " (" + reason + "): buscando el siguiente elemento de nivel 1");
    }
  }

  /**
   * Reads and returns an integer of length {@code byteLength} from the {@link ExtractorInput}.
   *
   * @param input The {@link ExtractorInput} from which to read.
   * @param byteLength The length of the integer being read.
   * @return The read integer value.
   * @throws IOException If an error occurs reading from the input.
   */
  private long readInteger(ExtractorInput input, int byteLength) throws IOException {
    input.readFully(scratch, 0, byteLength);
    long value = 0;
    for (int i = 0; i < byteLength; i++) {
      value = (value << 8) | (scratch[i] & 0xFF);
    }
    return value;
  }

  /**
   * Reads and returns a float of length {@code byteLength} from the {@link ExtractorInput}.
   *
   * @param input The {@link ExtractorInput} from which to read.
   * @param byteLength The length of the float being read.
   * @return The read float value.
   * @throws IOException If an error occurs reading from the input.
   */
  private double readFloat(ExtractorInput input, int byteLength) throws IOException {
    long integerValue = readInteger(input, byteLength);
    double floatValue;
    if (byteLength == VALID_FLOAT32_ELEMENT_SIZE_BYTES) {
      floatValue = Float.intBitsToFloat((int) integerValue);
    } else {
      floatValue = Double.longBitsToDouble(integerValue);
    }
    return floatValue;
  }

  /**
   * Reads a string of length {@code byteLength} from the {@link ExtractorInput}. Zero padding is
   * removed, so the returned string may be shorter than {@code byteLength}.
   *
   * @param input The {@link ExtractorInput} from which to read.
   * @param byteLength The length of the string being read, including zero padding.
   * @return The read string value.
   * @throws IOException If an error occurs reading from the input.
   */
  private static String readString(ExtractorInput input, int byteLength) throws IOException {
    if (byteLength == 0) {
      return "";
    }
    byte[] stringBytes = new byte[byteLength];
    input.readFully(stringBytes, 0, byteLength);
    // Remove zero padding.
    int trimmedLength = byteLength;
    while (trimmedLength > 0 && stringBytes[trimmedLength - 1] == 0) {
      trimmedLength--;
    }
    return new String(stringBytes, 0, trimmedLength);
  }

  /**
   * Used in {@link #masterElementsStack} to track when the current master element ends, so that
   * {@link EbmlProcessor#endMasterElement(int)} can be called.
   */
  private static final class MasterElement {

    private final int elementId;
    private final long elementEndPosition;

    private MasterElement(int elementId, long elementEndPosition) {
      this.elementId = elementId;
      this.elementEndPosition = elementEndPosition;
    }
  }
}

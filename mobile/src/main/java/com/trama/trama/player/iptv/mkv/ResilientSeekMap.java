/*
 * Copyright (C) 2026 Trama.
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

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import java.util.Arrays;

/**
 * Mapa de búsqueda para Matroska <b>sin índice fiable</b> (Cues ausentes, truncados o corruptos):
 * la posición en bytes se <b>estima</b> por interpolación lineal entre el inicio de los datos y su
 * final a partir de la duración (tasa de bits media), igual que hace VLC. Si hay CuePoints parciales,
 * se usan para el tramo que cubren y se estima solo el resto.
 *
 * <p>El extractor, al aterrizar en la posición estimada, resincroniza al siguiente clúster y, si el
 * código de tiempo del clúster queda lejos del pedido, pide un refinamiento ({@link #refinePosition})
 * con la tasa de bits local. En {@code SeekPoint.timeUs} se devuelve el tiempo pedido: ExoPlayer
 * descarta en decodificación las muestras anteriores al objetivo cuando se aterriza un poco antes.
 */
@UnstableApi
public final class ResilientSeekMap implements SeekMap {

  /** Interpolación lineal tiempo ↔ bytes sobre el tramo de datos (clústeres) del Segment. */
  public static final class Estimator {
    final long durationUs;
    final long dataStartPosition;
    final long dataEndPosition;

    public Estimator(long durationUs, long dataStartPosition, long dataEndPosition) {
      this.durationUs = durationUs;
      this.dataStartPosition = dataStartPosition;
      this.dataEndPosition = dataEndPosition;
    }

    public static boolean isUsable(long durationUs, long dataStartPosition, long dataEndPosition) {
      return durationUs != C.TIME_UNSET
          && durationUs > 0
          && dataStartPosition != C.INDEX_UNSET
          && dataStartPosition >= 0
          && dataEndPosition > dataStartPosition;
    }

    public long positionForTimeUs(long timeUs) {
      long t = Math.max(0, Math.min(timeUs, durationUs));
      double fraction = (double) t / durationUs;
      long position = dataStartPosition + (long) (fraction * (dataEndPosition - dataStartPosition));
      return clamp(position);
    }

    /**
     * Nueva posición a partir de un punto conocido (clúster en {@code knownPosition} con tiempo
     * {@code knownTimeUs}) y la tasa de bits media global.
     */
    public long refine(long knownPosition, long knownTimeUs, long targetTimeUs) {
      double bytesPerUs = (double) (dataEndPosition - dataStartPosition) / durationUs;
      long position = knownPosition + (long) ((targetTimeUs - knownTimeUs) * bytesPerUs);
      return clamp(position);
    }

    private long clamp(long position) {
      return Math.max(dataStartPosition, Math.min(position, dataEndPosition - 1));
    }
  }

  @Nullable private final SeekMap cueSeekMap;
  @Nullable private final long[] sortedCuePositions;
  private final long lastCueTimeUs;
  private final Estimator estimator;

  /**
   * @param cueSeekMap Mapa basado en CuePoints parciales, o {@code null} si no hay ninguno.
   * @param cuePositions Posiciones de clúster de esos CuePoints (para distinguir un salto exacto de
   *     uno estimado), o {@code null}.
   * @param lastCueTimeUs Último tiempo cubierto por los CuePoints, o {@link C#TIME_UNSET}.
   * @param estimator Interpolador para el tramo sin índice.
   */
  public ResilientSeekMap(
      @Nullable SeekMap cueSeekMap,
      @Nullable long[] cuePositions,
      long lastCueTimeUs,
      Estimator estimator) {
    this.cueSeekMap = cueSeekMap;
    if (cuePositions != null) {
      long[] copy = Arrays.copyOf(cuePositions, cuePositions.length);
      Arrays.sort(copy);
      this.sortedCuePositions = copy;
    } else {
      this.sortedCuePositions = null;
    }
    this.lastCueTimeUs = lastCueTimeUs;
    this.estimator = estimator;
  }

  @Override
  public boolean isSeekable() {
    return true;
  }

  @Override
  public long getDurationUs() {
    return estimator.durationUs;
  }

  @Override
  public SeekPoints getSeekPoints(long timeUs) {
    if (cueSeekMap != null && lastCueTimeUs != C.TIME_UNSET && timeUs <= lastCueTimeUs) {
      return cueSeekMap.getSeekPoints(timeUs);
    }
    long t = Math.max(0, Math.min(timeUs, estimator.durationUs));
    return new SeekPoints(new SeekPoint(t, estimator.positionForTimeUs(t)));
  }

  /** {@code true} si la posición no procede de un CuePoint conocido (hay que resincronizar y refinar). */
  public boolean isEstimatedPosition(long position) {
    return sortedCuePositions == null || Arrays.binarySearch(sortedCuePositions, position) < 0;
  }

  public long refinePosition(long knownPosition, long knownTimeUs, long targetTimeUs) {
    return estimator.refine(knownPosition, knownTimeUs, targetTimeUs);
  }

  public boolean hasPartialCues() {
    return cueSeekMap != null;
  }
}

/*
 * FfmpegVideoRenderer — renderer de vídeo FFmpeg para Media3 (Trama, V-4 · FASE 2F).
 *
 * Código PROPIO de Trama (Apache-2.0). Extiende el contrato público
 * androidx.media3.exoplayer.video.DecoderVideoRenderer. NO derivado de androidx/media (libgav1 /
 * libvpx) ni de c2b4ef9. El decode y la cola de frames los gestiona DecoderVideoRenderer; aquí se
 * crea el decoder, se entrega cada frame a la Surface y —FASE 2F— se **pacing-ea** la salida.
 *
 * ## FASE 2F — pacing de frames con VideoFrameReleaseHelper
 * `DecoderVideoRenderer` (base de las extensiones libvpx/libgav1/FFmpeg) NO tiene ajuste de
 * release-time a vsync: su bucle `while (drainOutputBuffer()) {}` pinta de golpe todos los frames
 * que estén a <30 ms de su hora. Con FFmpeg + frame-threading los frames llegan a ráfagas, así que
 * se pintaban 2-3 en un mismo vsync y ninguno en los siguientes -> judder aunque el fps medio fuese
 * correcto (medido en Google TV Streamer: ~50 fps decodificados, ~17 "renderizados", el resto
 * descartados o colapsados por SurfaceFlinger).
 *
 * `MediaCodecVideoRenderer` (ruta HW/SW MediaCodec) evita esto con
 * {@link VideoFrameReleaseHelper}: suaviza el timestamp de cada frame y lo alinea al vsync de la
 * pantalla. Aquí se integra el MISMO helper con el mismo ciclo de vida
 * (onStarted/onStopped/onPositionReset/onPlaybackSpeed/onSurfaceChanged) y, como esta ruta pinta
 * por CPU (no puede delegar el timing en {@code MediaCodec.releaseOutputBuffer(ns)}), se espera
 * hasta el release-time ajustado antes de hacer el blit. La espera es acotada y ocurre en el hilo
 * interno de playback de ExoPlayer (no en el hilo principal), igual que la ruta MediaCodec legacy.
 *
 * No cambia HW/SW MediaCodec (usan MediaCodecVideoRenderer). No toca el JNI ni la .so. No toca
 * LibVLC ni :ffmpegmin.
 */
package androidx.media3.decoder.ffmpeg;

import android.content.Context;
import android.os.Handler;
import android.view.Surface;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Log;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.RendererCapabilities.Capabilities;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoFrameReleaseHelper;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

/**
 * Renders video using {@link FfmpegVideoDecoder} (V-4 MVP: H.264, YUV420P 8-bit).
 *
 * <p>No es {@code final} a propósito: la app la extiende para acotar {@link #supportsFormat} a lo
 * que el JNI de vídeo puede entregar de verdad (8-bit 4:2:0 SDR). Este módulo no conoce esa
 * política, y {@link #supportsFormat} aquí sigue siendo "el decoder FFmpeg existe para el MIME".
 */
@UnstableApi
public class FfmpegVideoRenderer extends DecoderVideoRenderer {

  private static final String TAG = "FfmpegVideoRenderer";

  private static final int NUM_INPUT_BUFFERS = 4;
  private static final int NUM_OUTPUT_BUFFERS = 6;
  /** Fallback si el {@link Format} no declara {@code maxInputSize} (1080p H.264 comprimido cabe). */
  private static final int DEFAULT_INPUT_BUFFER_SIZE = 1280 * 720 * 6 / 5;

  // --- FASE 2F: pacing ---
  /** No merece la pena dormir para menos de esto (coste de context-switch). */
  private static final long MIN_SLEEP_US = 1_500L;
  /**
   * Tope de espera por frame. Los frames que llegan a {@code renderOutputBuffer} vienen ya a <30 ms
   * de su hora (lo garantiza {@code DecoderVideoRenderer.processOutputBuffer}); tras alinear a vsync
   * el margen real es de pocos ms. El tope es defensivo para no bloquear nunca el hilo de playback
   * más de ~un frame.
   */
  private static final long MAX_SLEEP_US = 24_000L;

  // --- FASE 2F: perillas de experimento (las fija el harness debug vía intent extras) ---
  /** {@code true} desactiva la espera de pacing (mide si frenar el drain provoca "frames tarde"). */
  public static volatile boolean EXPERIMENT_DISABLE_SLEEP = false;
  /** Umbral de "frame tarde" para descartar, en µs (base = 30_000). */
  public static volatile long EXPERIMENT_LATE_TOLERANCE_US = 30_000L;
  /** {@code >0} fuerza el número de hilos del decoder FFmpeg (0 = automático). */
  public static volatile int EXPERIMENT_THREADS = 0;

  private final Context context;
  private final int threads;

  @Nullable private FfmpegVideoDecoder decoder;
  @Nullable private VideoFrameReleaseHelper frameReleaseHelper;

  private boolean started;
  private boolean firstFrameRendered;
  private float mediaFrameRate = Format.NO_VALUE;
  /** Offset del stream (base de {@code positionUs} de {@code render()} = {@code presentationTimeUs + offset}). */
  private long streamOffsetUs;
  @Nullable private Surface pacedSurface;

  /** Índice monotónico de frame que se pasa al helper; se reinicia en {@link #onPositionReset}. */
  private long frameIndex;

  // Instantánea de tiempo por iteración del bucle de render (para estimar earlyUs sin positionUs).
  private long cyclePositionUs;
  private long cycleClockNs;
  private long cycleSleepBudgetUs;

  // Instrumentación (FASE 2F — prueba de aceptación).
  private int statFrames;
  private long statSleepSumUs;
  private long statSleepMaxUs;
  private long statBlitSumUs;
  private long statBlitMaxUs;
  private int statLateForRender; // frames que llegan ya tarde (earlyUs < 0) al pintar
  private long statEarlySumUs;
  private long statEarlyMinUs = Long.MAX_VALUE;
  private long statEarlyMaxUs = Long.MIN_VALUE;
  private long lastRenderCallNs;
  private long statRenderGapSumUs;
  private long statRenderGapMaxUs;
  private int statRenderGapCount;
  private int statRenderedAtWindowStart;
  private int statDroppedAtWindowStart;
  private long statDropEarlySumUs;
  private long statDropEarlyMinUs = Long.MAX_VALUE;
  private int statDropCount;

  public FfmpegVideoRenderer(
      Context context,
      long allowedJoiningTimeMs,
      @Nullable Handler eventHandler,
      @Nullable VideoRendererEventListener eventListener,
      int maxDroppedFramesToNotify) {
    this(
        context,
        allowedJoiningTimeMs,
        eventHandler,
        eventListener,
        maxDroppedFramesToNotify,
        // FASE 2F — decode software: usar hasta 4 núcleos (antes fijo a 2).
        /* threads= */ Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
  }

  public FfmpegVideoRenderer(
      Context context,
      long allowedJoiningTimeMs,
      @Nullable Handler eventHandler,
      @Nullable VideoRendererEventListener eventListener,
      int maxDroppedFramesToNotify,
      int threads) {
    super(allowedJoiningTimeMs, eventHandler, eventListener, maxDroppedFramesToNotify);
    this.context = context.getApplicationContext();
    this.threads = threads;
  }

  @Override
  public String getName() {
    return TAG;
  }

  // ---------------------------------------------------------------------------------------------
  // Ciclo de vida — VideoFrameReleaseHelper (mismo patrón que MediaCodecVideoRenderer).

  @Override
  protected void onEnabled(boolean joining, boolean mayRenderStartOfStream)
      throws ExoPlaybackException {
    super.onEnabled(joining, mayRenderStartOfStream);
    if (frameReleaseHelper == null) {
      frameReleaseHelper = new VideoFrameReleaseHelper(context);
    }
  }

  @Override
  protected void onStarted() {
    super.onStarted();
    started = true;
    if (frameReleaseHelper != null) {
      frameReleaseHelper.onStarted();
    }
  }

  @Override
  protected void onStopped() {
    started = false;
    if (frameReleaseHelper != null) {
      frameReleaseHelper.onStopped();
    }
    super.onStopped();
  }

  @Override
  protected void onPositionReset(long positionUs, boolean joining, boolean sampleStreamIsResetToKeyFrame)
      throws ExoPlaybackException {
    super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame);
    frameIndex = 0;
    firstFrameRendered = false;
    if (frameReleaseHelper != null) {
      frameReleaseHelper.onPositionReset();
    }
  }

  @Override
  protected void onDisabled() {
    pacedSurface = null;
    if (frameReleaseHelper != null) {
      frameReleaseHelper.onSurfaceChanged(/* surface= */ null);
    }
    super.onDisabled();
  }

  @Override
  protected void onInputFormatChanged(FormatHolder formatHolder) throws ExoPlaybackException {
    @Nullable Format format = formatHolder.format;
    if (format != null && format.frameRate != Format.NO_VALUE && format.frameRate > 0f) {
      mediaFrameRate = format.frameRate;
      if (frameReleaseHelper != null) {
        frameReleaseHelper.setSurfaceMediaFrameRate(mediaFrameRate);
      }
    }
    super.onInputFormatChanged(formatHolder);
  }

  @Override
  protected void onStreamChanged(
      Format[] formats, long startPositionUs, long offsetUs, MediaSource.MediaPeriodId mediaPeriodId)
      throws ExoPlaybackException {
    super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId);
    streamOffsetUs = offsetUs;
  }

  @Override
  public void setPlaybackSpeed(float currentPlaybackSpeed, float targetPlaybackSpeed)
      throws ExoPlaybackException {
    super.setPlaybackSpeed(currentPlaybackSpeed, targetPlaybackSpeed);
    if (frameReleaseHelper != null) {
      frameReleaseHelper.onPlaybackSpeed(currentPlaybackSpeed);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Bucle de render.

  @Override
  public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
    long nowNs = getClock().nanoTime();
    if (lastRenderCallNs != 0L) {
      long gapUs = (nowNs - lastRenderCallNs) / 1_000L;
      statRenderGapSumUs += gapUs;
      statRenderGapMaxUs = Math.max(statRenderGapMaxUs, gapUs);
      statRenderGapCount++;
    }
    lastRenderCallNs = nowNs;
    cyclePositionUs = positionUs;
    cycleClockNs = nowNs;
    cycleSleepBudgetUs = MAX_SLEEP_US;
    super.render(positionUs, elapsedRealtimeUs);
  }

  @Override
  protected boolean shouldDropOutputBuffer(long earlyUs, long elapsedRealtimeUs) {
    boolean drop = earlyUs < -EXPERIMENT_LATE_TOLERANCE_US;
    if (drop) {
      statDropEarlySumUs += earlyUs;
      statDropEarlyMinUs = Math.min(statDropEarlyMinUs, earlyUs);
      statDropCount++;
    }
    return drop;
  }

  @Override
  protected void renderOutputBuffer(
      VideoDecoderOutputBuffer outputBuffer, long presentationTimeUs, Format outputFormat)
      throws DecoderException {
    maybePaceToVsync(presentationTimeUs);
    frameIndex++;

    long blitStartNs = getClock().nanoTime();
    super.renderOutputBuffer(outputBuffer, presentationTimeUs, outputFormat);
    long blitUs = (getClock().nanoTime() - blitStartNs) / 1_000L;

    firstFrameRendered = true;
    statBlitSumUs += blitUs;
    statBlitMaxUs = Math.max(statBlitMaxUs, blitUs);
    if (++statFrames >= 128) {
      logPacingStats();
    }
  }

  /**
   * Alinea el frame al vsync ({@link VideoFrameReleaseHelper#adjustReleaseTime}) y espera —de forma
   * acotada, en el hilo interno de playback— hasta su release-time. Solo cuando la reproducción está
   * en marcha y ya se pintó el primer frame; el primer frame y los frames tardíos se pintan ya.
   */
  private void maybePaceToVsync(long presentationTimeUs) {
    VideoFrameReleaseHelper helper = frameReleaseHelper;
    if (helper == null || !started || !firstFrameRendered) {
      return;
    }
    long nowNs = getClock().nanoTime();
    long elapsedInCycleUs = (nowNs - cycleClockNs) / 1_000L;
    // cyclePositionUs (de render()) está en la base "raw" (incluye streamOffsetUs); presentationTimeUs
    // no. Igualamos igual que DecoderVideoRenderer.processOutputBuffer (bufferTimeUs - positionUs).
    long earlyUs = (presentationTimeUs + streamOffsetUs) - cyclePositionUs - elapsedInCycleUs;
    statEarlySumUs += earlyUs;
    statEarlyMinUs = Math.min(statEarlyMinUs, earlyUs);
    statEarlyMaxUs = Math.max(statEarlyMaxUs, earlyUs);
    if (earlyUs < 0) {
      statLateForRender++;
    }
    // Fuera de la ventana útil: muy tarde (que lo pinte/descarte la base) o absurdamente pronto.
    if (earlyUs < MIN_SLEEP_US || earlyUs > 500_000L) {
      return;
    }

    long frameDurationNs =
        mediaFrameRate != Format.NO_VALUE && mediaFrameRate > 0f
            ? (long) (C.NANOS_PER_SECOND / mediaFrameRate)
            : C.TIME_UNSET;
    long unadjustedReleaseTimeNs = nowNs + earlyUs * 1_000L;
    long adjustedReleaseTimeNs =
        helper.adjustReleaseTime(
            unadjustedReleaseTimeNs, presentationTimeUs, frameDurationNs, frameIndex);

    if (EXPERIMENT_DISABLE_SLEEP) {
      return;
    }
    long sleepUs = (adjustedReleaseTimeNs - getClock().nanoTime()) / 1_000L;
    sleepUs = Math.min(sleepUs, cycleSleepBudgetUs);
    if (sleepUs < MIN_SLEEP_US) {
      return;
    }
    sleepUs = Math.min(sleepUs, MAX_SLEEP_US);
    cycleSleepBudgetUs -= sleepUs;
    statSleepSumUs += sleepUs;
    statSleepMaxUs = Math.max(statSleepMaxUs, sleepUs);
    try {
      Thread.sleep(sleepUs / 1_000L, (int) ((sleepUs % 1_000L) * 1_000L));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void logPacingStats() {
    int rendered = decoderCounters != null ? decoderCounters.renderedOutputBufferCount : 0;
    int dropped = decoderCounters != null ? decoderCounters.droppedBufferCount : 0;
    int dRendered = rendered - statRenderedAtWindowStart;
    int dDropped = dropped - statDroppedAtWindowStart;
    statRenderedAtWindowStart = rendered;
    statDroppedAtWindowStart = dropped;
    Log.d(
        TAG,
        "FFMPEG_PACING: rendered+"
            + dRendered
            + " dropped+"
            + dDropped
            + " sleepAvgMs="
            + fmt1(statSleepSumUs / (double) statFrames / 1000d)
            + " sleepMaxMs="
            + fmt1(statSleepMaxUs / 1000d)
            + " blitAvgMs="
            + fmt1(statBlitSumUs / (double) statFrames / 1000d)
            + " blitMaxMs="
            + fmt1(statBlitMaxUs / 1000d)
            + " lateAtRender="
            + statLateForRender
            + " earlyAvgMs="
            + fmt1(statEarlySumUs / (double) statFrames / 1000d)
            + " earlyMinMs="
            + fmt1(statEarlyMinUs / 1000d)
            + " earlyMaxMs="
            + fmt1(statEarlyMaxUs / 1000d)
            + " renderGapAvgMs="
            + fmt1(statRenderGapCount > 0 ? statRenderGapSumUs / (double) statRenderGapCount / 1000d : 0d)
            + " renderGapMaxMs="
            + fmt1(statRenderGapMaxUs / 1000d)
            + " dropEarlyAvgMs="
            + fmt1(statDropCount > 0 ? statDropEarlySumUs / (double) statDropCount / 1000d : 0d)
            + " dropEarlyMinMs="
            + fmt1(statDropCount > 0 ? statDropEarlyMinUs / 1000d : 0d)
            + " sleep="
            + (EXPERIMENT_DISABLE_SLEEP ? "off" : "on")
            + " lateTolMs="
            + (EXPERIMENT_LATE_TOLERANCE_US / 1000L));
    statFrames = 0;
    statSleepSumUs = 0;
    statSleepMaxUs = 0;
    statBlitSumUs = 0;
    statBlitMaxUs = 0;
    statLateForRender = 0;
    statEarlySumUs = 0;
    statEarlyMinUs = Long.MAX_VALUE;
    statEarlyMaxUs = Long.MIN_VALUE;
    statRenderGapSumUs = 0;
    statRenderGapMaxUs = 0;
    statRenderGapCount = 0;
    statDropEarlySumUs = 0;
    statDropEarlyMinUs = Long.MAX_VALUE;
    statDropCount = 0;
  }

  private static String fmt1(double v) {
    return String.valueOf(Math.round(v * 10d) / 10d);
  }

  @Override
  public @Capabilities int supportsFormat(Format format) {
    @Nullable String mimeType = format.sampleMimeType;
    if (!FfmpegLibrary.isAvailable() || mimeType == null || !MimeTypes.isVideo(mimeType)) {
      return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
    }
    if (!FfmpegVideoDecoder.isVideoMimeType(mimeType) || !FfmpegLibrary.supportsFormat(mimeType)) {
      return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE);
    }
    if (format.cryptoType != C.CRYPTO_TYPE_NONE) {
      return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_DRM);
    }
    return RendererCapabilities.create(
        C.FORMAT_HANDLED,
        RendererCapabilities.ADAPTIVE_NOT_SEAMLESS,
        RendererCapabilities.TUNNELING_NOT_SUPPORTED);
  }

  @Override
  protected FfmpegVideoDecoder createDecoder(Format format, @Nullable CryptoConfig cryptoConfig)
      throws DecoderException {
    int initialInputBufferSize =
        format.maxInputSize != Format.NO_VALUE ? format.maxInputSize : DEFAULT_INPUT_BUFFER_SIZE;
    int effectiveThreads = EXPERIMENT_THREADS > 0 ? EXPERIMENT_THREADS : threads;
    Log.d(TAG, "FFMPEG_PACING: createDecoder threads=" + effectiveThreads);
    FfmpegVideoDecoder decoder =
        new FfmpegVideoDecoder(
            format, NUM_INPUT_BUFFERS, NUM_OUTPUT_BUFFERS, initialInputBufferSize, effectiveThreads);
    this.decoder = decoder;
    return decoder;
  }

  @Override
  protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer outputBuffer, Surface surface)
      throws DecoderException {
    if (decoder == null) {
      throw new FfmpegDecoderException("Failed to render output buffer to surface: decoder is not set.");
    }
    if (surface != pacedSurface) {
      pacedSurface = surface;
      if (frameReleaseHelper != null) {
        frameReleaseHelper.onSurfaceChanged(surface);
      }
    }
    decoder.renderToSurface(outputBuffer, surface);
  }

  @Override
  protected void setDecoderOutputMode(@C.VideoOutputMode int outputMode) {
    if (decoder != null) {
      decoder.setOutputMode(outputMode);
    }
  }

  /** {@link FfmpegVideoDecoder#getStreamColorInfo()} of the active decoder, or {@code null}. */
  @Nullable
  public androidx.media3.common.ColorInfo getStreamColorInfo() {
    return decoder != null ? decoder.getStreamColorInfo() : null;
  }
}

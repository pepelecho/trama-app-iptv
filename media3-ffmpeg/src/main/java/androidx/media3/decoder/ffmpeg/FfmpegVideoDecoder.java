/*
 * FfmpegVideoDecoder — decoder de vídeo FFmpeg para :media3-ffmpeg (Trama, V-4).
 *
 * Código PROPIO de Trama (Apache-2.0). Escrito desde cero siguiendo el contrato público de
 * androidx.media3 (SimpleDecoder + VideoDecoderOutputBuffer). NO derivado de androidx/media
 * (libgav1 / libvpx) ni del motor histórico c2b4ef9.
 *
 * V-4: H.264 (y HEVC a nivel de infraestructura). V-5.2: MPEG-1/2 (broadcast). Pixel format
 * YUV420P 8-bit; cualquier otro (10-bit, 4:2:2, 4:4:4) -> se descarta el frame y solo se falla si
 * el stream es sistemáticamente incompatible (MAX_CONSECUTIVE_UNSUPPORTED_PIXFMT). El PTS del sample
 * se conserva (packet->pts -> best_effort_timestamp -> VideoDecoderOutputBuffer.timeUs). NO hace
 * A/V sync ni deinterlace: la sincronización la controla DecoderVideoRenderer.
 *
 * <p>V-5.2: {@code send_packet}/{@code receive_frame} NO es 1:1 (reordenación B-frames + frame
 * threading). {@code ffmpeg_video_jni.cc} drena el decoder por completo tras cada send y encola los
 * frames; {@link #decode} sigue siendo 1 entrada -> 1 salida y recibe los frames de uno en uno de
 * esa cola. Sin cambios de estructura aquí.
 */
package androidx.media3.decoder.ffmpeg;

import static com.google.common.base.Preconditions.checkNotNull;

import android.os.Process;
import android.view.Surface;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Log;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import java.nio.ByteBuffer;

/** FFmpeg video decoder (V-4 MVP). */
@UnstableApi
public final class FfmpegVideoDecoder
    extends SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, FfmpegDecoderException> {

  // LINT.IfChange — contrato con ffmpeg_video_jni.cc.
  public static final int VIDEO_DECODER_OK = 0;
  public static final int VIDEO_DECODER_NO_FRAME = 1;
  public static final int VIDEO_DECODER_ERROR_INVALID_DATA = -1;
  public static final int VIDEO_DECODER_ERROR_OTHER = -2;
  public static final int VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT = -3;
  public static final int VIDEO_DECODER_ERROR_INIT_BUFFER_FAILED = -4;
  // LINT.ThenChange(../../../../../jni/ffmpeg_video_jni.cc)

  /**
   * V-5.1: un pixel format no soportado (10-bit, 4:2:2/4:4:4) NO debe matar la reproducción en el
   * primer frame — se toleran hasta este número de frames consecutivos descartándolos; si el stream
   * es sistemáticamente incompatible, se falla con excepción para que una capa superior lo sepa.
   */
  private static final int MAX_CONSECUTIVE_UNSUPPORTED_PIXFMT = 20;

  private static final String TAG = "FfmpegVideoDecoder";

  /**
   * FASE 2 (SOLO experimento debug, lo fija el harness vía intent extra). Con {@code threads=1}
   * FFmpeg decodifica de forma síncrona en el hilo {@code "ExoPlayer:SimpleDecoder"} de Media3, que
   * hereda {@code THREAD_PRIORITY_AUDIO} (nice −16) del hilo de playback. Hipótesis: eso deja al
   * hilo interno de playback de ExoPlayer sin CPU para llamar a {@code render()} con regularidad en
   * SoCs débiles. Con este flag, la 1ª llamada a {@link #decode} baja la prioridad de SU PROPIO
   * hilo a {@code THREAD_PRIORITY_DEFAULT} (0) — reducción moderada y explícita, por debajo de la
   * prioridad de audio pero sin llegar a background. `false` en producción.
   */
  public static volatile boolean EXPERIMENT_LOWER_DECODE_THREAD_PRIORITY = false;

  private final String codecName;
  @Nullable private final byte[] extraData;
  private final int threads;

  private long nativeContext;
  private volatile @C.VideoOutputMode int outputMode;
  @Nullable private volatile ColorInfo streamColorInfo;
  private int consecutiveUnsupportedPixfmt;
  private boolean decodeThreadPriorityHandled;

  /**
   * @param format Input format (its {@code sampleMimeType} must be a video type supported by the
   *     FFmpeg build).
   * @param numInputBuffers Number of input buffers.
   * @param numOutputBuffers Number of output buffers.
   * @param initialInputBufferSize Initial size of each input buffer, in bytes.
   * @param threads Frame/slice threads for the FFmpeg decoder ({@code > 0}); adds latency.
   */
  public FfmpegVideoDecoder(
      Format format,
      int numInputBuffers,
      int numOutputBuffers,
      int initialInputBufferSize,
      int threads)
      throws FfmpegDecoderException {
    super(
        new DecoderInputBuffer[numInputBuffers],
        new VideoDecoderOutputBuffer[numOutputBuffers]);
    if (!FfmpegLibrary.isAvailable()) {
      throw new FfmpegDecoderException("Failed to load FFmpeg native library.");
    }
    checkNotNull(format.sampleMimeType);
    codecName = checkNotNull(FfmpegLibrary.getCodecName(format.sampleMimeType));
    extraData = getExtraData(format);
    this.threads = threads;
    nativeContext = ffmpegVideoInitialize(codecName, extraData, threads);
    if (nativeContext == 0) {
      throw new FfmpegDecoderException(
          "Failed to initialize FFmpeg video decoder for " + codecName + ".");
    }
    setInitialInputBufferSize(initialInputBufferSize);
  }

  @Override
  public String getName() {
    return "ffmpeg" + FfmpegLibrary.getVersion() + "-" + codecName;
  }

  public void setOutputMode(@C.VideoOutputMode int outputMode) {
    this.outputMode = outputMode;
  }

  /**
   * {@link ColorInfo} of the current stream as reported by FFmpeg (valid after the first decoded
   * frame). Never fabricated: unknown fields stay unset. HDR (BT2020 / ST2084 / HLG / 10-bit) is
   * represented as-is; no tone mapping.
   */
  @Nullable
  public ColorInfo getStreamColorInfo() {
    return streamColorInfo;
  }

  @Override
  protected DecoderInputBuffer createInputBuffer() {
    return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
  }

  @Override
  protected VideoDecoderOutputBuffer createOutputBuffer() {
    return new VideoDecoderOutputBuffer(this::releaseOutputBuffer);
  }

  @Override
  protected FfmpegDecoderException createUnexpectedDecodeException(Throwable error) {
    return new FfmpegDecoderException("Unexpected FFmpeg video decode error", error);
  }

  /**
   * FASE 2 — corre en el hilo {@code "ExoPlayer:SimpleDecoder"} (el que ejecuta {@link #decode}).
   * Registra tid / nombre / prioridad Java / nice antes; si el experimento está activo, baja la
   * prioridad de ESTE hilo y registra el nice después. Una sola vez por decoder.
   */
  private void logAndMaybeLowerDecodeThreadPriority() {
    Thread self = Thread.currentThread();
    int tid = Process.myTid();
    int niceBefore = safeGetThreadPriority(tid);
    Log.d(
        TAG,
        "FFVID_THREADPRIO: ffmpegThreads="
            + threads
            + " thread='"
            + self.getName()
            + "' javaId="
            + self.getId()
            + " javaPrio="
            + self.getPriority()
            + " tid="
            + tid
            + " niceBefore="
            + niceBefore
            + " experiment="
            + EXPERIMENT_LOWER_DECODE_THREAD_PRIORITY);
    if (!EXPERIMENT_LOWER_DECODE_THREAD_PRIORITY) {
      return;
    }
    int target = Process.THREAD_PRIORITY_DEFAULT; // 0: por debajo de AUDIO(-16), sin llegar a background
    try {
      Process.setThreadPriority(tid, target);
      Log.d(
          TAG,
          "FFVID_THREADPRIO: setThreadPriority(tid="
              + tid
              + ", target="
              + target
              + ") OK  niceAfter="
              + safeGetThreadPriority(tid));
    } catch (Throwable t) {
      Log.d(TAG, "FFVID_THREADPRIO: setThreadPriority FAILED: " + t);
    }
  }

  private static int safeGetThreadPriority(int tid) {
    try {
      return Process.getThreadPriority(tid);
    } catch (Throwable t) {
      return Integer.MIN_VALUE;
    }
  }

  @Override
  @Nullable
  protected FfmpegDecoderException decode(
      DecoderInputBuffer inputBuffer, VideoDecoderOutputBuffer outputBuffer, boolean reset) {
    if (!decodeThreadPriorityHandled) {
      decodeThreadPriorityHandled = true;
      logAndMaybeLowerDecodeThreadPriority();
    }
    if (reset) {
      consecutiveUnsupportedPixfmt = 0;
      nativeContext = ffmpegVideoContextOrFlush(nativeContext);
      if (nativeContext == 0) {
        return new FfmpegDecoderException("Failed to reset FFmpeg video decoder.");
      }
    }

    ByteBuffer inputData = checkNotNull(inputBuffer.data);
    int inputSize = inputData.limit();
    int sendResult =
        ffmpegVideoSendPacket(nativeContext, inputData, inputSize, inputBuffer.timeUs);
    if (sendResult == VIDEO_DECODER_ERROR_INVALID_DATA) {
      // Sample corrupto: se pierde este frame pero la reproducción continúa.
      outputBuffer.shouldBeSkipped = true;
      return null;
    }
    if (sendResult < 0) {
      return new FfmpegDecoderException("ffmpegVideoSendPacket error " + sendResult);
    }

    outputBuffer.init(inputBuffer.timeUs, outputMode, /* supplementalData= */ null);
    int receiveResult =
        ffmpegVideoReceiveFrame(nativeContext, outputBuffer, outputBuffer.shouldBeSkipped);
    switch (receiveResult) {
      case VIDEO_DECODER_OK:
        consecutiveUnsupportedPixfmt = 0;
        maybeUpdateColorInfo();
        outputBuffer.format = inputBuffer.format;
        return null;
      case VIDEO_DECODER_NO_FRAME:
        // Decoder retrasado (B-frames / frame threading): aún no hay frame que mostrar.
        outputBuffer.shouldBeSkipped = true;
        return null;
      case VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT:
        // 10-bit / 4:2:2 / 4:4:4: el JNI de vídeo solo entrega YUV420P 8-bit. Se descarta el frame;
        // solo se falla si el stream es sistemáticamente incompatible (V-5.1).
        if (++consecutiveUnsupportedPixfmt >= MAX_CONSECUTIVE_UNSUPPORTED_PIXFMT) {
          return new FfmpegDecoderException(
              "Pixel format no soportado por FFmpeg vídeo (10-bit / 4:2:2 / 4:4:4): "
                  + consecutiveUnsupportedPixfmt
                  + " frames consecutivos. Ver ffmpeg_video_jni.cc.");
        }
        outputBuffer.shouldBeSkipped = true;
        return null;
      case VIDEO_DECODER_ERROR_INVALID_DATA:
        outputBuffer.shouldBeSkipped = true;
        return null;
      default:
        return new FfmpegDecoderException("ffmpegVideoReceiveFrame error " + receiveResult);
    }
  }

  @Override
  public void release() {
    super.release(); // Detiene el hilo de decode; después es seguro liberar el contexto nativo.
    if (nativeContext != 0) {
      ffmpegVideoRelease(nativeContext);
      nativeContext = 0;
    }
  }

  private void maybeUpdateColorInfo() {
    if (streamColorInfo != null) {
      return;
    }
    ColorInfo built =
        FfmpegVideoColors.build(
            ffmpegVideoGetColorSpace(nativeContext),
            ffmpegVideoGetColorRange(nativeContext),
            ffmpegVideoGetColorTransfer(nativeContext),
            ffmpegVideoGetColorPrimaries(nativeContext),
            ffmpegVideoGetBitDepth(nativeContext));
    streamColorInfo = built;
  }

  /**
   * Renders the output buffer to a {@link Surface} (native ANativeWindow path). Takes ownership of
   * the buffer and releases it.
   */
  /* package */ void renderToSurface(VideoDecoderOutputBuffer outputBuffer, Surface surface)
      throws FfmpegDecoderException {
    int result = ffmpegVideoRenderFrame(nativeContext, surface, outputBuffer);
    outputBuffer.release();
    if (result != VIDEO_DECODER_OK) {
      throw new FfmpegDecoderException("ffmpegVideoRenderFrame error " + result);
    }
  }

  @Nullable
  @VisibleForTesting
  public static byte[] getExtraData(Format format) {
    if (format.initializationData.isEmpty()) {
      return null;
    }
    // H.264: [SPS][PPS]; HEVC: [VPS][SPS][PPS]. FFmpeg acepta la concatenación como extradata
    // Annex-B (start codes ya presentes en initializationData que da el TsExtractor).
    int totalLength = 0;
    for (byte[] data : format.initializationData) {
      totalLength += data.length;
    }
    byte[] extraData = new byte[totalLength];
    int offset = 0;
    for (byte[] data : format.initializationData) {
      System.arraycopy(data, 0, extraData, offset, data.length);
      offset += data.length;
    }
    return extraData;
  }

  /** Returns whether {@code mimeType} is a video type this decoder can attempt. */
  public static boolean isVideoMimeType(@Nullable String mimeType) {
    return MimeTypes.VIDEO_H264.equals(mimeType)
        || MimeTypes.VIDEO_H265.equals(mimeType)
        || MimeTypes.VIDEO_MPEG2.equals(mimeType) // TRAMA V-5.2
        || MimeTypes.VIDEO_MPEG.equals(mimeType) // TRAMA V-5.2
        || MimeTypes.VIDEO_VP9.equals(mimeType); // TRAMA V-5.3 (Fase A: FORCE_FFMPEG / prueba)
  }

  private long ffmpegVideoContextOrFlush(long context) {
    if (context == 0) {
      return 0;
    }
    ffmpegVideoFlush(context);
    return context;
  }

  // --- TRAMA: modo de pintado (ffmpeg_video_jni.cc, gRenderMode) ---

  /** YV12 directo sobre la Surface; RGBA+swscale solo si la geometría YV12 falla. Por defecto. */
  public static final int RENDER_MODE_AUTO = 0;
  /**
   * Siempre RGBX_8888 + swscale. Para el emulador de Android Studio con gfxstream: acepta YV12 pero
   * lo compone como pantalla verde, así que el fallback automático nunca salta.
   */
  public static final int RENDER_MODE_RGBA = 1;

  /**
   * Fija el modo de pintado para todos los decoders del proceso. Llamar antes de crear el
   * reproductor. Devuelve {@code false} si la librería nativa no está o es anterior a este símbolo
   * (la {@code libffmpegJNI.so} vendorizada hay que recompilarla con el workflow
   * {@code build-media3-ffmpeg.yml}); en ese caso no cambia nada y no lanza.
   */
  public static boolean setRenderMode(int mode) {
    if (!FfmpegLibrary.isAvailable()) {
      return false;
    }
    try {
      ffmpegVideoSetRenderMode(mode);
      return true;
    } catch (UnsatisfiedLinkError e) {
      Log.w(TAG, "libffmpegJNI.so sin ffmpegVideoSetRenderMode (recompilar con el workflow): " + e);
      return false;
    }
  }

  private static native void ffmpegVideoSetRenderMode(int mode);

  // --- JNI (ffmpeg_video_jni.cc) ---
  private native long ffmpegVideoInitialize(String codecName, @Nullable byte[] extraData, int threads);

  private native int ffmpegVideoSendPacket(long context, ByteBuffer data, int size, long inputTimeUs);

  private native int ffmpegVideoReceiveFrame(
      long context, VideoDecoderOutputBuffer outputBuffer, boolean decodeOnly);

  private native int ffmpegVideoRenderFrame(
      long context, Surface surface, VideoDecoderOutputBuffer outputBuffer);

  private native void ffmpegVideoFlush(long context);

  private native void ffmpegVideoRelease(long context);

  private native int ffmpegVideoGetColorSpace(long context);

  private native int ffmpegVideoGetColorTransfer(long context);

  private native int ffmpegVideoGetColorPrimaries(long context);

  private native int ffmpegVideoGetColorRange(long context);

  private native int ffmpegVideoGetBitDepth(long context);
}

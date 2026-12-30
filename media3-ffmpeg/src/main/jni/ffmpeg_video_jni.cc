/*
 * ffmpeg_video_jni.cc — puente JNI de VÍDEO para :media3-ffmpeg (Trama, V-4).
 *
 * Código PROPIO de Trama (Apache-2.0). NO derivado de androidx/media ni de c2b4ef9.
 * Sigue el mismo estilo que el ffmpeg_jni.cc de audio (vendorizado) pero es independiente:
 * expone una interfaz JNI pequeña y estable para
 *   FfmpegVideoDecoder  ->  avcodec_send_packet / avcodec_receive_frame
 *   render              ->  ANativeWindow (YV12 directo; RGBA+swscale como fallback, o forzado
 *                           con ffmpegVideoSetRenderMode(RENDER_MODE_RGBA) — emulador/gfxstream)
 *
 * Sincronización temporal: la controla DecoderVideoRenderer en Java. Este código NO es el
 * reloj maestro, NO hace A/V sync. Solo conserva el PTS (packet->pts -> best_effort_timestamp
 * -> VideoDecoderOutputBuffer.timeUs).
 *
 * V-5.2: avcodec_send_packet / avcodec_receive_frame NO es 1:1. Códecs con reordenación de
 * B-frames (MPEG-1/2) y/o frame-threading pueden no entregar frame en el receive inmediato tras
 * un send. Tras cada send se drena el decoder por COMPLETO (bucle receive hasta EAGAIN/EOF) y los
 * frames se encolan en VideoContext::frameQueue; ffmpegVideoReceiveFrame entrega uno por llamada.
 * Así SimpleDecoder (estrictamente 1 entrada -> 1 salida) recibe todos los frames sin perder
 * ninguno. Sin cambios en Java ni en el renderer.
 *
 * MVP: solo pixel format AV_PIX_FMT_YUV420P (8-bit). Cualquier otro -> error controlado
 * (VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT). No se corrompen frames silenciosamente.
 * La info de color (primaries/transfer/range/space/bitdepth) se conserva y se expone a Java
 * para construir ColorInfo sin destruir información (BT2020/ST2084/HLG/10-bit representables).
 */
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <mutex>

extern "C" {
#ifdef __cplusplus
#define __STDC_CONSTANT_MACROS
#ifdef _STDINT_H
#undef _STDINT_H
#endif
#include <stdint.h>
#endif
#include <libavcodec/avcodec.h>
#include <libavutil/error.h>
#include <libavutil/pixdesc.h>
#include <libswscale/swscale.h>
}

#define LOG_TAG "ffmpeg_video_jni"
#define LOGE(...) ((void)__android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__))
#define LOGW(...) ((void)__android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__))
#define LOGD(...) ((void)__android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__))

#define VIDEO_FUNC(RETURN_TYPE, NAME, ...)                        \
  extern "C" {                                                    \
  JNIEXPORT RETURN_TYPE                                           \
  Java_androidx_media3_decoder_ffmpeg_FfmpegVideoDecoder_##NAME(  \
      JNIEnv* env, jobject thiz, ##__VA_ARGS__);                  \
  }                                                               \
  JNIEXPORT RETURN_TYPE                                           \
  Java_androidx_media3_decoder_ffmpeg_FfmpegVideoDecoder_##NAME(  \
      JNIEnv* env, jobject thiz, ##__VA_ARGS__)

// LINT.IfChange
static const int VIDEO_DECODER_OK = 0;
static const int VIDEO_DECODER_NO_FRAME = 1;
static const int VIDEO_DECODER_ERROR_INVALID_DATA = -1;
static const int VIDEO_DECODER_ERROR_OTHER = -2;
static const int VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT = -3;
static const int VIDEO_DECODER_ERROR_INIT_BUFFER_FAILED = -4;

// VideoDecoderOutputBuffer.COLORSPACE_*
static const int COLORSPACE_UNKNOWN = 0;
static const int COLORSPACE_BT601 = 1;
static const int COLORSPACE_BT709 = 2;
static const int COLORSPACE_BT2020 = 3;
// LINT.ThenChange(../java/androidx/media3/decoder/ffmpeg/FfmpegVideoDecoder.java)

static const int ERROR_STRING_BUFFER_LENGTH = 256;
static const uint32_t WINDOW_FORMAT_YV12 = 0x32315659;  // HAL_PIXEL_FORMAT_YV12

// Modo de pintado (FfmpegVideoDecoder.RENDER_MODE_*). Lo fija Java con ffmpegVideoSetRenderMode.
//  AUTO (0): YV12 directo; RGBA+swscale solo si la geometría YV12 falla. Es la ruta rápida y la
//            de dispositivos reales.
//  RGBA (1): siempre RGBX_8888 + swscale. Necesario en el emulador de Android Studio con la pila
//            gráfica gfxstream (imágenes API 35+): acepta la geometría YV12 pero la compone como
//            pantalla verde, así que el fallback automático nunca salta (2026-10-02).
static const int RENDER_MODE_AUTO = 0;
static const int RENDER_MODE_RGBA = 1;
static volatile int gRenderMode = RENDER_MODE_AUTO;

// V-5.2: tope de frames decodificados en espera. En régimen la cola tiene ~profundidad de
// reordenación (1-4). El tope solo actúa si el renderer se atasca (surface perdida, presión
// extrema): se descarta el frame más antiguo -> glitch visual, nunca bloqueo ni packet perdido.
static const size_t MAX_QUEUED_FRAMES = 8;

struct VideoContext {
  AVCodecContext* codec = nullptr;
  std::deque<AVFrame*> frameQueue;  // frames decodificados pendientes de entregar (FIFO, display order)
  SwsContext* sws = nullptr;
  int swsW = 0;
  int swsH = 0;
};

// Cached JNI ids for VideoDecoderOutputBuffer / DecoderOutputBuffer.
static jmethodID initForYuvFrameMethod = nullptr;
static jfieldID dataField = nullptr;
static jfieldID yuvPlanesField = nullptr;
static jfieldID widthField = nullptr;
static jfieldID heightField = nullptr;
static jfieldID yStrideField = nullptr;
static jfieldID uvStrideField = nullptr;
static jfieldID timeUsField = nullptr;

static void logError(const char* functionName, int errorNumber) {
  char buffer[ERROR_STRING_BUFFER_LENGTH];
  av_strerror(errorNumber, buffer, ERROR_STRING_BUFFER_LENGTH);
  LOGE("Error in %s: %s", functionName, buffer);
}

static void clearFrameQueue(VideoContext* vc) {
  for (AVFrame* f : vc->frameQueue) {
    av_frame_free(&f);
  }
  vc->frameQueue.clear();
}

// V-5.2: drena TODOS los frames listos del decoder hacia frameQueue (bucle receive hasta
// EAGAIN/EOF). Se llama siempre en el hilo de decode de SimpleDecoder — único que toca
// frameQueue — así que no necesita cerrojo.
static void drainDecoderFrames(VideoContext* vc) {
  for (;;) {
    AVFrame* f = av_frame_alloc();
    if (!f) return;
    int r = avcodec_receive_frame(vc->codec, f);
    if (r < 0) {
      if (r != AVERROR(EAGAIN) && r != AVERROR_EOF) {
        logError("avcodec_receive_frame(video)", r);
      }
      av_frame_free(&f);
      return;
    }
    if (vc->frameQueue.size() >= MAX_QUEUED_FRAMES) {
      AVFrame* oldest = vc->frameQueue.front();
      vc->frameQueue.pop_front();
      av_frame_free(&oldest);
    }
    vc->frameQueue.push_back(f);
  }
}

// NOTA: NO se define JNI_OnLoad aquí — lo define ffmpeg_jni.cc (audio, vendorizado) y solo puede
// haber uno por librería. Los ids de JNI se cachean de forma perezosa la primera vez que se usan
// (en ffmpegVideoInitialize, que es la primera llamada al puente de vídeo y ocurre en un hilo
// Java con el classloader de la app).

static std::once_flag idsOnce;
static bool idsCached = false;

static void cacheJniIds(JNIEnv* env) {
  jclass outCls = env->FindClass("androidx/media3/decoder/VideoDecoderOutputBuffer");
  jclass baseCls = env->FindClass("androidx/media3/decoder/DecoderOutputBuffer");
  if (!outCls || !baseCls) {
    LOGE("cacheJniIds: FindClass failed");
    return;
  }
  initForYuvFrameMethod = env->GetMethodID(outCls, "initForYuvFrame", "(IIIII)Z");
  dataField = env->GetFieldID(outCls, "data", "Ljava/nio/ByteBuffer;");
  yuvPlanesField = env->GetFieldID(outCls, "yuvPlanes", "[Ljava/nio/ByteBuffer;");
  widthField = env->GetFieldID(outCls, "width", "I");
  heightField = env->GetFieldID(outCls, "height", "I");
  yStrideField = env->GetFieldID(outCls, "yStride", "I");
  uvStrideField = env->GetFieldID(outCls, "uvStride", "I");
  timeUsField = env->GetFieldID(baseCls, "timeUs", "J");
  idsCached = initForYuvFrameMethod && dataField && yuvPlanesField && widthField &&
              heightField && yStrideField && uvStrideField && timeUsField;
  if (!idsCached) LOGE("cacheJniIds: id lookup failed");
}

static bool ensureJniIds(JNIEnv* env) {
  std::call_once(idsOnce, [env]() { cacheJniIds(env); });
  return idsCached;
}

static const AVCodec* findVideoDecoder(JNIEnv* env, jstring codecName) {
  if (!codecName) return nullptr;
  const char* name = env->GetStringUTFChars(codecName, nullptr);
  const AVCodec* codec = avcodec_find_decoder_by_name(name);
  env->ReleaseStringUTFChars(codecName, name);
  return codec;
}

static void releaseVideoContext(VideoContext* vc) {
  if (!vc) return;
  if (vc->sws) sws_freeContext(vc->sws);
  clearFrameQueue(vc);
  if (vc->codec) avcodec_free_context(&vc->codec);
  delete vc;
}

VIDEO_FUNC(jlong, ffmpegVideoInitialize, jstring codecName, jbyteArray extraData,
           jint threads) {
  if (!ensureJniIds(env)) {
    LOGE("ffmpegVideoInitialize: JNI ids no disponibles.");
    return 0L;
  }
  const AVCodec* codec = findVideoDecoder(env, codecName);
  if (!codec) {
    LOGE("Video codec not found.");
    return 0L;
  }
  VideoContext* vc = new VideoContext();
  vc->codec = avcodec_alloc_context3(codec);
  if (!vc->codec) {
    LOGE("Failed to allocate video context.");
    releaseVideoContext(vc);
    return 0L;
  }
  if (extraData) {
    jsize size = env->GetArrayLength(extraData);
    vc->codec->extradata =
        (uint8_t*)av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!vc->codec->extradata) {
      LOGE("Failed to allocate video extradata.");
      releaseVideoContext(vc);
      return 0L;
    }
    env->GetByteArrayRegion(extraData, 0, size, (jbyte*)vc->codec->extradata);
    vc->codec->extradata_size = size;
  }
  if (threads > 0) {
    vc->codec->thread_count = threads;
    vc->codec->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
  }
  vc->codec->err_recognition = AV_EF_IGNORE_ERR;
  int result = avcodec_open2(vc->codec, codec, nullptr);
  if (result < 0) {
    logError("avcodec_open2(video)", result);
    releaseVideoContext(vc);
    return 0L;
  }
  return (jlong)vc;
}

VIDEO_FUNC(jint, ffmpegVideoSendPacket, jlong context, jobject data, jint size,
           jlong inputTimeUs) {
  VideoContext* vc = (VideoContext*)context;
  if (!vc || !vc->codec) return VIDEO_DECODER_ERROR_OTHER;
  // Drena primero: deja el decoder vacío para que avcodec_send_packet no devuelva EAGAIN.
  drainDecoderFrames(vc);
  uint8_t* buffer = size > 0 ? (uint8_t*)env->GetDirectBufferAddress(data) : nullptr;
  AVPacket* packet = av_packet_alloc();
  if (!packet) return VIDEO_DECODER_ERROR_OTHER;
  packet->data = buffer;
  packet->size = size;
  packet->pts = inputTimeUs;
  packet->dts = AV_NOPTS_VALUE;
  int result = avcodec_send_packet(vc->codec, size > 0 ? packet : nullptr);
  av_packet_free(&packet);
  if (result == AVERROR(EAGAIN)) {
    // No debería ocurrir tras drenar el decoder. Se descarta este packet (glitch puntual),
    // nunca es fatal para la reproducción.
    LOGW("avcodec_send_packet EAGAIN tras drenar; packet descartado.");
    drainDecoderFrames(vc);
    return VIDEO_DECODER_OK;
  }
  if (result < 0 && result != AVERROR_EOF) {
    logError("avcodec_send_packet(video)", result);
    return result == AVERROR_INVALIDDATA ? VIDEO_DECODER_ERROR_INVALID_DATA
                                         : VIDEO_DECODER_ERROR_OTHER;
  }
  // Drena de nuevo: recoge los frames que ya estén listos tras este packet.
  drainDecoderFrames(vc);
  return VIDEO_DECODER_OK;
}

static int colorspaceFor(AVColorSpace space) {
  switch (space) {
    case AVCOL_SPC_BT709:
      return COLORSPACE_BT709;
    case AVCOL_SPC_BT470BG:
    case AVCOL_SPC_SMPTE170M:
    case AVCOL_SPC_SMPTE240M:
      return COLORSPACE_BT601;
    case AVCOL_SPC_BT2020_NCL:
    case AVCOL_SPC_BT2020_CL:
      return COLORSPACE_BT2020;
    default:
      return COLORSPACE_UNKNOWN;
  }
}

VIDEO_FUNC(jint, ffmpegVideoReceiveFrame, jlong context, jobject outputBuffer,
           jboolean decodeOnly) {
  VideoContext* vc = (VideoContext*)context;
  if (!vc || !vc->codec || !idsCached) return VIDEO_DECODER_ERROR_OTHER;

  // V-5.2: los frames se drenan en ffmpegVideoSendPacket. Aquí solo se entrega el siguiente.
  if (vc->frameQueue.empty()) {
    return VIDEO_DECODER_NO_FRAME;
  }
  AVFrame* frame = vc->frameQueue.front();
  vc->frameQueue.pop_front();

  const long ptsUs = frame->best_effort_timestamp != AV_NOPTS_VALUE
                         ? (long)frame->best_effort_timestamp
                         : (frame->pts != AV_NOPTS_VALUE ? (long)frame->pts : -1);
  if (ptsUs >= 0) {
    env->SetLongField(outputBuffer, timeUsField, (jlong)ptsUs);
  }

  if (decodeOnly) {
    av_frame_free(&frame);
    return VIDEO_DECODER_OK;  // Java lo marcará como shouldBeSkipped; no se copia el frame.
  }

  // MVP: solo YUV420P 8-bit. Cualquier otro pixel format -> error controlado.
  if (frame->format != AV_PIX_FMT_YUV420P && frame->format != AV_PIX_FMT_YUVJ420P) {
    const char* name = av_get_pix_fmt_name((AVPixelFormat)frame->format);
    LOGW("Pixel format no soportado por el MVP V-4: %s (id=%d). Frame descartado.",
         name ? name : "?", frame->format);
    av_frame_free(&frame);
    return VIDEO_DECODER_ERROR_UNSUPPORTED_PIXFMT;
  }

  int width = frame->width;
  int height = frame->height;
  int yStride = width;             // salida empaquetada (stride == width)
  int uvStride = (width + 1) / 2;
  int uvHeight = (height + 1) / 2;
  int colorspace = colorspaceFor(frame->colorspace);

  jboolean ok = env->CallBooleanMethod(outputBuffer, initForYuvFrameMethod, width,
                                       height, yStride, uvStride, colorspace);
  if (env->ExceptionCheck()) {
    env->ExceptionDescribe();
    env->ExceptionClear();
    av_frame_free(&frame);
    return VIDEO_DECODER_ERROR_INIT_BUFFER_FAILED;
  }
  if (!ok) {
    LOGE("initForYuvFrame devolvió false (%dx%d).", width, height);
    av_frame_free(&frame);
    return VIDEO_DECODER_ERROR_INIT_BUFFER_FAILED;
  }

  jobject dataBB = env->GetObjectField(outputBuffer, dataField);
  uint8_t* dst = (uint8_t*)env->GetDirectBufferAddress(dataBB);
  if (!dst) {
    av_frame_free(&frame);
    return VIDEO_DECODER_ERROR_INIT_BUFFER_FAILED;
  }
  // Layout de initForYuvFrame: [Y: yStride*height][U: uvStride*uvHeight][V: uvStride*uvHeight]
  uint8_t* dstY = dst;
  uint8_t* dstU = dstY + (size_t)yStride * height;
  uint8_t* dstV = dstU + (size_t)uvStride * uvHeight;
  for (int r = 0; r < height; r++) {
    memcpy(dstY + (size_t)r * yStride, frame->data[0] + (size_t)r * frame->linesize[0], width);
  }
  for (int r = 0; r < uvHeight; r++) {
    memcpy(dstU + (size_t)r * uvStride, frame->data[1] + (size_t)r * frame->linesize[1], uvStride);
    memcpy(dstV + (size_t)r * uvStride, frame->data[2] + (size_t)r * frame->linesize[2], uvStride);
  }

  av_frame_free(&frame);
  return VIDEO_DECODER_OK;
}

// --- Getters de color (válidos tras el primer ffmpegVideoReceiveFrame == OK) ---

VIDEO_FUNC(jint, ffmpegVideoGetColorSpace, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  return vc && vc->codec ? (jint)vc->codec->colorspace : (jint)AVCOL_SPC_UNSPECIFIED;
}
VIDEO_FUNC(jint, ffmpegVideoGetColorTransfer, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  return vc && vc->codec ? (jint)vc->codec->color_trc : (jint)AVCOL_TRC_UNSPECIFIED;
}
VIDEO_FUNC(jint, ffmpegVideoGetColorPrimaries, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  return vc && vc->codec ? (jint)vc->codec->color_primaries : (jint)AVCOL_PRI_UNSPECIFIED;
}
VIDEO_FUNC(jint, ffmpegVideoGetColorRange, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  return vc && vc->codec ? (jint)vc->codec->color_range : (jint)AVCOL_RANGE_UNSPECIFIED;
}
VIDEO_FUNC(jint, ffmpegVideoGetBitDepth, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  if (!vc || !vc->codec) return 8;
  const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(vc->codec->pix_fmt);
  return d ? (jint)d->comp[0].depth : 8;
}

VIDEO_FUNC(void, ffmpegVideoFlush, jlong context) {
  VideoContext* vc = (VideoContext*)context;
  if (!vc) return;
  if (vc->codec) avcodec_flush_buffers(vc->codec);
  clearFrameQueue(vc);  // V-5.2: descarta los frames encolados del stream anterior.
}

VIDEO_FUNC(void, ffmpegVideoRelease, jlong context) {
  releaseVideoContext((VideoContext*)context);
}

// --- Render YUV420P -> Surface ---
// Primario: geometría YV12 (sin conversión; SurfaceFlinger hace YUV->RGB en composición).
// Fallback: RGBX_8888 + swscale (para dispositivos que rechacen la geometría YV12).

static int renderYv12(ANativeWindow* window, JNIEnv* env, jobject outputBuffer,
                      int width, int height) {
  if (ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_YV12) != 0) {
    return -1;
  }
  ANativeWindow_Buffer out;
  if (ANativeWindow_lock(window, &out, nullptr) != 0) return -1;
  if ((uint32_t)out.format != WINDOW_FORMAT_YV12) {
    ANativeWindow_unlockAndPost(window);
    return -1;
  }
  jobjectArray planes = (jobjectArray)env->GetObjectField(outputBuffer, yuvPlanesField);
  jint yStride = env->GetIntField(outputBuffer, yStrideField);
  jint uvStride = env->GetIntField(outputBuffer, uvStrideField);
  int uvHeight = (height + 1) / 2;
  uint8_t* srcY = (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 0));
  uint8_t* srcU = (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 1));
  uint8_t* srcV = (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 2));

  int dstYStride = out.stride;
  int dstCStride = (out.stride / 2 + 15) & ~15;  // HAL YV12: chroma stride align 16
  uint8_t* dstY = (uint8_t*)out.bits;
  uint8_t* dstV = dstY + (size_t)dstYStride * height;
  uint8_t* dstU = dstV + (size_t)dstCStride * uvHeight;
  for (int r = 0; r < height; r++) {
    memcpy(dstY + (size_t)r * dstYStride, srcY + (size_t)r * yStride, width);
  }
  for (int r = 0; r < uvHeight; r++) {
    memcpy(dstV + (size_t)r * dstCStride, srcV + (size_t)r * uvStride, (width + 1) / 2);
    memcpy(dstU + (size_t)r * dstCStride, srcU + (size_t)r * uvStride, (width + 1) / 2);
  }
  ANativeWindow_unlockAndPost(window);
  return 0;
}

static int renderRgbaViaSws(VideoContext* vc, ANativeWindow* window, JNIEnv* env,
                            jobject outputBuffer, int width, int height) {
  if (ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBX_8888) != 0) {
    return -1;
  }
  ANativeWindow_Buffer out;
  if (ANativeWindow_lock(window, &out, nullptr) != 0) return -1;

  if (!vc->sws || vc->swsW != width || vc->swsH != height) {
    if (vc->sws) sws_freeContext(vc->sws);
    vc->sws = sws_getContext(width, height, AV_PIX_FMT_YUV420P, width, height,
                             AV_PIX_FMT_RGBA, SWS_BILINEAR, nullptr, nullptr, nullptr);
    vc->swsW = width;
    vc->swsH = height;
  }
  if (!vc->sws) {
    ANativeWindow_unlockAndPost(window);
    return -1;
  }
  jobjectArray planes = (jobjectArray)env->GetObjectField(outputBuffer, yuvPlanesField);
  jint yStride = env->GetIntField(outputBuffer, yStrideField);
  jint uvStride = env->GetIntField(outputBuffer, uvStrideField);
  const uint8_t* src[4] = {
      (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 0)),
      (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 1)),
      (uint8_t*)env->GetDirectBufferAddress(env->GetObjectArrayElement(planes, 2)), nullptr};
  int srcStride[4] = {yStride, uvStride, uvStride, 0};
  uint8_t* dst[4] = {(uint8_t*)out.bits, nullptr, nullptr, nullptr};
  int dstStride[4] = {out.stride * 4, 0, 0, 0};
  sws_scale(vc->sws, src, srcStride, 0, height, dst, dstStride);
  ANativeWindow_unlockAndPost(window);
  return 0;
}

VIDEO_FUNC(jint, ffmpegVideoRenderFrame, jlong context, jobject surface,
           jobject outputBuffer) {
  VideoContext* vc = (VideoContext*)context;
  if (!vc || !surface || !outputBuffer || !idsCached) return VIDEO_DECODER_ERROR_OTHER;
  ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
  if (!window) {
    LOGE("ANativeWindow_fromSurface devolvió null.");
    return VIDEO_DECODER_ERROR_OTHER;
  }
  int width = env->GetIntField(outputBuffer, widthField);
  int height = env->GetIntField(outputBuffer, heightField);
  int rc = -1;
  if (gRenderMode != RENDER_MODE_RGBA) {
    rc = renderYv12(window, env, outputBuffer, width, height);
  }
  if (rc != 0) {
    rc = renderRgbaViaSws(vc, window, env, outputBuffer, width, height);
  }
  ANativeWindow_release(window);
  return rc == 0 ? VIDEO_DECODER_OK : VIDEO_DECODER_ERROR_OTHER;
}

// Método ESTÁTICO en Java (el segundo parámetro es jclass; el macro lo declara jobject, ABI
// equivalente). Afecta a todos los decoders del proceso; se fija antes de crear el reproductor.
VIDEO_FUNC(void, ffmpegVideoSetRenderMode, jint mode) {
  int m = (mode == RENDER_MODE_RGBA) ? RENDER_MODE_RGBA : RENDER_MODE_AUTO;
  if (m != gRenderMode) {
    LOGD("render mode -> %s", m == RENDER_MODE_RGBA ? "RGBA (RGBX_8888 + swscale)" : "AUTO (YV12 directo)");
  }
  gRenderMode = m;
}

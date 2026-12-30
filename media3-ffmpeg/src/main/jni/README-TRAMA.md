# :media3-ffmpeg / jni

- `ffmpeg_jni.cc` — **verbatim** del tag oficial `1.11.0` de `androidx/media`
  (`libraries/decoder_ffmpeg/src/main/jni/`). Solo AUDIO. No modificar salvo actualización de versión.
- `ffmpeg_video_jni.cc` — **código propio de Trama** (V-4). Puente JNI de VÍDEO
  (`avcodec_send_packet` / `avcodec_receive_frame` / `ANativeWindow`). Apache-2.0, desde cero.
  **V-5.2 (drain):** `send_packet`/`receive_frame` NO es 1:1 — con reordenación de B-frames
  (MPEG-1/2) y frame-threading el `receive` inmediato tras un `send` puede devolver `EAGAIN` y el
  frame se perdía (MPEG-2 = 0 frames renderizados, pantalla negra). Ahora tras cada `send` se
  drena el decoder por completo (`receive` en bucle) hacia `VideoContext::frameQueue` (FIFO, tope
  `MAX_QUEUED_FRAMES=8`, descarta el más antiguo bajo presión) y `ffmpegVideoReceiveFrame` entrega
  uno por llamada. Java y el renderer sin cambios.
- `CMakeLists.txt`, `build_ffmpeg.sh` — base de androidx/media 1.11.0 **con cambios V-4/V-5.2/V-5.3
  de Trama** (marcados con `# TRAMA`): `--enable-swscale`, enlace de `libswscale` y de
  `ffmpeg_video_jni.cc`; decoders de vídeo `h264` `hevc` (V-4) + `mpeg1video` `mpeg2video` (V-5.2)
  + `vp9` (V-5.3); parsers `h264` `hevc` `mpegvideo` `vp9` (activados por `trama_video_parser_for`
  según los decoders solicitados — el nombre del parser no siempre coincide con el del decoder).

## Cómo se produce `libffmpegJNI.so`

**Vía normal (CI):** el workflow `.github/workflows/build-media3-ffmpeg.yml`:

1. clona FFmpeg `release/6.0` en `media3-ffmpeg/src/main/jni/ffmpeg/`,
2. ejecuta `build_ffmpeg.sh` con NDK r26b, `ANDROID_ABI=21` y
   `ENABLED_DECODERS=(... audio ... h264 hevc mpeg1video mpeg2video vp9)` (el script añade los
   parsers de vídeo) — se recompilan las **4 ABIs** (arm64-v8a, armeabi-v7a, x86, x86_64),
3. compila `ffmpeg_jni.cc` + `ffmpeg_video_jni.cc` con `CMakeLists.txt` (cmake + ninja) para las
   4 ABIs → `libffmpegJNI.so`,
4. verifica: sin NEEDED `libav*/libsw*` (estático), símbolos `Java_androidx_media3_decoder_ffmpeg_*`
   > 0 **y** símbolos `FfmpegVideoDecoder_*` > 0 (vídeo presente),
5. sube el artefacto `media3-ffmpeg-jniLibs`.

Descargar ese artefacto y copiar `<abi>/libffmpegJNI.so` a `media3-ffmpeg/src/main/jniLibs/<abi>/`.
Anotar aquí el SHA del commit y el nº de run:

    libffmpegJNI.so — 2026-08-30, rama libvlc-only @ 95bd1ae (SOLO AUDIO — pre-V-4)
      FFmpeg release/6.0 · NDK build 11579264 (r26d) · Android API 21 · ABIs: arm64-v8a,
      armeabi-v7a, x86, x86_64 · estático · 9 símbolos JNI · stripped ~1.6–1.8 MB por ABI
      ENABLED_DECODERS: vorbis opus flac alac mp3 aac ac3 eac3 dca truehd amrnb amrwb pcm_mulaw pcm_alaw

    libffmpegJNI.so — 2026-09-01, rama libvlc-only (V-4: AUDIO + VÍDEO h264/hevc)
      FFmpeg release/6.0 · NDK r26d (11579264) · Android API 21 · ABIs: arm64-v8a (4.6 MB),
      armeabi-v7a (4.0 MB), x86 (5.2 MB), x86_64 (5.3 MB) · estático (solo NEEDED libandroid/
      liblog/libm/libdl/libc) · stripped · 9 símbolos JNI de audio + 11 de vídeo
      (Java_androidx_media3_decoder_ffmpeg_FfmpegVideoDecoder_*)
      ENABLED_DECODERS: vorbis opus flac alac mp3 aac ac3 eac3 dca truehd amrnb amrwb pcm_mulaw
        pcm_alaw + h264 hevc (+ parsers h264/hevc) + swscale
      Nota: el primer run falló por `duplicate symbol: JNI_OnLoad` (audio + vídeo). Corregido
        quitando JNI_OnLoad de ffmpeg_video_jni.cc (ids cacheados con std::call_once).

    libffmpegJNI.so — 2026-09-01, rama libvlc-only (V-5.2: + MPEG-1/2 vídeo)
      Igual que el run V-4 + decoders de vídeo `mpeg1video` `mpeg2video` (+ parser `mpegvideo`).
      MPEG-2 broadcast = 8-bit YUV420P → JNI de vídeo SIN cambios. Motivo: `H262Reader` de Media3
      entrega `video/mpeg2` y ni MediaCodec (el Pixel de pruebas no trae decoder MPEG-2) ni antes
      FFmpeg podían con él. Config FFmpeg idéntica salvo `--enable-decoder=mpeg1video,mpeg2video
      --enable-parser=mpegvideo`.
      ABIs recompiladas: arm64-v8a (4736064 B), armeabi-v7a (4165600 B), x86 (5378716 B),
        x86_64 (5448136 B). Estático (NEEDED solo libandroid/liblog/libm/libdl/libc). Stripped,
        NDK r26d (11579264). 12 símbolos JNI de audio + 12 de vídeo (…FfmpegVideoDecoder_*).
        Decoder long_names verificados en las 4 ABIs: "H.264 / AVC…", "H.265 / HEVC…",
        "MPEG-1 video", "MPEG-2 video".
      commit libvlc-only @ cbd745a (build_ffmpeg.sh + workflow V-5.2). El primer run falló en el
        paso de verificación: FFmpeg ≥ 5.1 mueve `CONFIG_*_DECODER` de `config.h` a
        `config_components.h`; corregido en cbd745a (grep sobre ambos).
      ⚠️ Con este build MPEG-2 se DECODIFICABA (framesDecoded subía, 0 errores, pixfmt OK) pero el
        renderer no pintaba nada (framesRendered=0): el JNI hacía `send` + 1 solo `receive` y con
        la reordenación de MPEG-2 devolvía EAGAIN → frame perdido. → arreglado (drain, ver arriba)
        → REQUIERE OTRO run del workflow.

    libffmpegJNI.so — 2026-09-01, rama libvlc-only (V-5.2 drain: MPEG-2 render fix)
      `ffmpeg_video_jni.cc` drena `avcodec_receive_frame` en bucle tras cada `send`
      (FIFO `VideoContext::frameQueue`, tope 8). Cambio SOLO nativo; Java/renderer sin tocar.
      commit libvlc-only @ ef7c4e1. ABIs (estático, stripped, NDK r26d, 12 símbolos JNI audio +
      12 vídeo):
        arm64-v8a   4740016 B  sha256 91580762618994c6…
        armeabi-v7a 4168048 B  sha256 0a8ef6e3d5cc8458…
        x86         5382972 B  sha256 5c28a22e0ec5f8db…
        x86_64      5452408 B  sha256 e8520e268cbedf36…
      Validado en dispositivo (Pixel 10 Pro, sha256 del .so en el APK == artefacto):
        1778339 MPEG-2 720x576 + MP2 -> ffmpegLavc60.3.100-mpeg2video, first frame 879ms,
          framesRendered 876/887 (antes 0/516), 0 dropped, pos 1:1, imagen OK (peine de
          entrelazado en movimiento = sin deinterlace, limitación conocida).
        50321  H.264 -e ffmpeg -> 866/880, 0 dropped, imagen limpia (sin regresión).
        1138826 HEVC 8-bit -e ffmpeg -> 1008/1020, 0 dropped, tiempo real, imagen limpia.
        1868968 HEVC Main10 10-bit -e ffmpeg -> rechazo controlado de yuv420p10le (sin crash;
          en `auto` el selector nunca elige FFmpeg para 10-bit).

    libffmpegJNI.so — V-5.3 Fase A (2026-09-02, rama libvlc-only): + decoder de vídeo `vp9` nativo
      de FFmpeg (+ parser `vp9`). Config idéntica salvo `--enable-decoder=vp9 --enable-parser=vp9`.
      Fase A cablea VP9 en `getCodecName` + `isVideoMimeType` → disponible por `-e videoDecoder
      ffmpeg` / prueba explícita. **`FfmpegVideoSupport` NO incluye VP9 todavía** → `AUTO` sigue sin
      elegir FFmpeg para VP9 (MediaCodec HW/SW cubre VP9 en casi todo Android). VP9 Profile 0 =
      8-bit YUV420P → JNI sin cambios; Profile 2 (10-bit) lo rechaza el JNI (= HEVC Main10, V-6).
      El drain de V-5.2 ya maneja los superframes de VP9 (varios frames por packet).
      run #___ / commit ___ / tamaños ___  (rellenar tras el workflow — Fase B)

**Vía local (opcional):** clonar FFmpeg en `./ffmpeg/`, ejecutar `build_ffmpeg.sh` y dejar que
Gradle compile por CMake (bloque `externalNativeBuild` de `build.gradle.kts`, solo si existe
`./ffmpeg/`). No soportado en Windows.

## Codecs habilitados

- AUDIO (mapeo en `FfmpegLibrary.getCodecName`): AAC, MP3, AC3, E-AC3 (+JOC), TrueHD,
  DTS / DTS-HD / DTS-Express (`dca`), Vorbis, Opus, AMR-NB, AMR-WB, FLAC, ALAC,
  G.711 A-law / µ-law.
- VÍDEO: `h264`, `hevc` (V-4), `mpeg1video`, `mpeg2video` (V-5.2), `vp9` (V-5.3) + parsers
  `h264`/`hevc`/`mpegvideo`/`vp9`.
  Validado end-to-end en tiempo real (`FfmpegVideoSupport` los declara compatibles → el selector
  `AUTO` puede caer a FFmpeg): **H.264 8-bit YUV420P** (V-5) y **MPEG-1/2 8-bit YUV420P** (V-5.2).
  Compilado y cableado pero **NO** en `FfmpegVideoSupport` (solo `-e videoDecoder ffmpeg` / prueba):
  **HEVC 8-bit** (decodifica pero no en tiempo real a 4K), **VP9 8-bit** (V-5.3 Fase A — pendiente
  validación en dispositivo Fase B; MediaCodec HW/SW ya cubre VP9 en casi todo Android).
  Pixel formats no 4:2:0-8-bit (10-bit, 4:2:2, 4:4:4): se descartan los frames; se falla solo si el
  stream es sistemáticamente incompatible (`MAX_CONSECUTIVE_UNSUPPORTED_PIXFMT`). Deinterlace: no
  (necesita avfilter) → MPEG-2 interlazado se ve con peine.

## Modo de pintado RGBA (emulador) — 2026-10-02

`ffmpeg_video_jni.cc` pinta por defecto con geometría **YV12 directa** sobre `ANativeWindow` y cae a
RGBX_8888 + swscale solo si la geometría falla. El emulador de Android Studio con la pila gráfica
**gfxstream** (imágenes API 35+, p. ej. `sdk_gphone16k_x86_64`) acepta YV12 pero lo compone como
**pantalla verde**, así que el fallback nunca saltaba. Nuevo símbolo JNI
`FfmpegVideoDecoder.ffmpegVideoSetRenderMode(int)` (`RENDER_MODE_AUTO=0` / `RENDER_MODE_RGBA=1`):
la app lo fija a RGBA cuando `EmulatorDetector.isEmulator`. En dispositivo real no cambia nada.

**Hay que recompilar `libffmpegJNI.so`** (las 4 ABIs: Actions → "Build media3-ffmpeg" → `all`) y
vendorizar `<abi>/libffmpegJNI.so`. Hasta entonces `FfmpegVideoDecoder.setRenderMode` devuelve
`false` (símbolo ausente) y la app deja el vídeo del emulador en MediaCodec para no mostrar verde.
El paso "Verify" del workflow comprueba que el símbolo existe.
      Vendorizado 2026-10-02 sobre el commit 79926c3 (workflow all, 4 ABIs, 21 símbolos JNI, estático): arm64-v8a 5525800 B (sha256 40cfcf49d99a50b9…), armeabi-v7a 4984204 B (sha256 354c82e884b5ee4b…), x86 6609544 B (sha256 3cc4f524c1a1b62c…), x86_64 6428264 B (sha256 9dbc06cbce180c3d…)

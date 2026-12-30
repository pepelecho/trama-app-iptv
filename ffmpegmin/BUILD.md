# Construir `libtramaffmpeg.so`

FFmpeg mínimo para la **grabación** de Trama (remux `-c copy` a MPEG-TS + sondeo de
duración/formato). Sustituye a `ffmpeg-kit` (~33 MB → ~3 MB).

## Cómo

GitHub → **Actions → "Build ffmpeg-min" → Run workflow** (elige las ABIs).

El workflow (`.github/workflows/build-ffmpeg-min.yml`):

1. Descarga FFmpeg n9.0.1.
2. Por cada ABI: `configure` con `--disable-everything --disable-network --enable-small` + solo
   los demuxers/muxer/parsers/bsf de contenedor (ver `NOTICE`), `make install` a un prefix.
3. Compila `src/main/cpp/tramaffmpeg.c` + `tramaffmpeg_jni.c` contra las estáticas de ese prefix
   y enlaza `libtramaffmpeg.so` (con `-Wl,-z,max-page-size=16384` para Android 15+).
4. `llvm-strip`.
5. Sube el artefacto `ffmpeg-min-jniLibs` con `<abi>/libtramaffmpeg.so`.

## Instalar

Descargar el artefacto y copiar su contenido a `ffmpegmin/src/main/jniLibs/`:

```
ffmpegmin/src/main/jniLibs/arm64-v8a/libtramaffmpeg.so
ffmpegmin/src/main/jniLibs/armeabi-v7a/libtramaffmpeg.so
ffmpegmin/src/main/jniLibs/x86_64/libtramaffmpeg.so
```

El módulo compila sin las `.so`; `TramaFfmpeg.isAvailable()` devuelve `false` y las llamadas
lanzan `IOException` — sin crash.

## Verificación

- `readelf -d libtramaffmpeg.so` NO debe tener `NEEDED` de `libav*.so` (todo estático).
- No debe llevar decoders: `strings libtramaffmpeg.so | grep -c h264_decoder` → 0.

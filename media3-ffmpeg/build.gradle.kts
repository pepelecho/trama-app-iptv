// Extensión de audio FFmpeg de Media3 — decoder de AUDIO por software para el motor nuevo
// (player/iptv/*). NO sustituye a MediaCodec: se usa con `EXTENSION_RENDERER_MODE_ON`, solo
// cuando MediaCodec no soporta el formato de audio.
//
// El código Java de `src/main/java/androidx/media3/decoder/ffmpeg/` está VENDORIZADO VERBATIM del
// tag oficial `1.11.0` de `androidx/media` (`libraries/decoder_ffmpeg/`, Apache-2.0). No es una
// copia de `c2b4ef9` ni de terceros. Deviaciones respecto al original, mínimas y documentadas:
//   - No se vendoriza `ExperimentalFfmpegVideoRenderer.java` (el usuario excluye vídeo FFmpeg en
//     esta fase). `ffmpeg_jni.cc` del tag 1.11.0 ya es solo de audio.
//   - No se vendoriza `package-info.java` (`@NonNullApi`, solo afecta al análisis estático que
//     Trama no ejecuta; arrastraría deps de anotaciones sin efecto en runtime).
//   - En `FfmpegLibrary.java` se quita un `{@link ExperimentalFfmpegVideoRenderer}` de un Javadoc.
//   - `FfmpegVideoRenderer` (propio de Trama, no del tag) deja de ser `final`: la app lo extiende
//     (`IptvFfmpegVideoRenderer`) para que `supportsFormat` rechace 10-bit/HDR, que el JNI de vídeo
//     no entrega (yuv420p10le → UNSUPPORTED_PIXFMT); si no, el TrackSelector le daba HEVC Main10 y
//     fallaba tras 20 frames descartados.
// El original monorepo usa `plugins { id("media3.android-library") }` y `project(":lib-decoder")`
// / `project(":lib-exoplayer")`; aquí se sustituyen por los artefactos Maven publicados de
// Media3 1.11.0 (mismo criterio que la propia extensión seguiría fuera del monorepo).
//
// La librería nativa `libffmpegJNI.so` (4 ABIs) la produce el workflow
// `.github/workflows/build-media3-ffmpeg.yml` (FFmpeg 6.0 estático + `ffmpeg_jni.cc`, patrón de
// :ffmpegmin) y se vendoriza en `src/main/jniLibs/<abi>/`. El módulo compila sin ella;
// `FfmpegLibrary.isAvailable()` devuelve false hasta que esté presente.
//
// Independiente de :ffmpegmin (aquel es solo remux de grabación, sin códecs) y de LibVLC.

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "androidx.media3.decoder.ffmpeg"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
    }

    // Igual que la extensión oficial: solo se configura el build nativo por CMake si el checkout
    // de FFmpeg está presente (compilación local completa según el README oficial). En Trama la
    // vía normal es la .so vendorizada en jniLibs/ desde el workflow, así que este bloque queda
    // inerte y AGP ignora `src/main/jni/CMakeLists.txt`.
    if (project.file("src/main/jni/ffmpeg").exists()) {
        externalNativeBuild.cmake.path = file("src/main/jni/CMakeLists.txt")
        externalNativeBuild.cmake.version = "3.22.1+"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // Sustituyen a project(":lib-decoder") / project(":lib-exoplayer") del monorepo.
    api(libs.media3.decoder)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.common)
    implementation(libs.guava)
    implementation(libs.androidx.annotation)
    // Solo anotaciones de código fuente (@MonotonicNonNull en FfmpegLibrary); sin efecto en runtime.
    compileOnly(libs.checkerframework.qual)
}

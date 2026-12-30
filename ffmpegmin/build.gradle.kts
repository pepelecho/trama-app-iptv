// FFmpeg mínimo propio de Trama para la GRABACIÓN (remux + probe).
//
// Sustituyó a la antigua dependencia de grabación (un FFmpeg COMPLETO — cientos de
// decoders/encoders/muxers + libav*.so dinámicas ≈ 33 MB sin comprimir). La grabación solo hace
// remux `-c copy` a MPEG-TS y sondeo de duración/formato: CERO códec, CERO red. Aquí se
// vendoriza un `libtramaffmpeg.so` con FFmpeg n9.0.1 compilado
// `--disable-everything --disable-network --enable-small` + solo demuxers/muxer/parsers/bsf de
// contenedor → ~3 MB.
//
// Mismo patrón que `:libmpv`: la .so se compila aparte (ver BUILD.md /
// .github/workflows/build-ffmpeg-min.yml) y se coloca en `src/main/jniLibs/<abi>/`. El módulo
// compila igual sin ella; `TramaFfmpeg.isAvailable()` devuelve false y las llamadas lanzan.

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.trama.trama.ffmpegmin"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    compileOnly(libs.androidx.annotation)
}
